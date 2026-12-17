package com.mediq.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * #PH5-DAT-S3: trên PostgreSQL thật (chỉ V1 + V2, không seed) kiểm chứng
 * <ul>
 * <li>trigger {@code fn_prevent_mutation()} chặn UPDATE, DELETE và TRUNCATE trên {@code audit_logs} và
 * {@code revisions};</li>
 * <li>các truy vấn phân trang cursor, hàng đợi Admin, tìm kiếm FTS và tìm theo tác giả dùng được chỉ mục. Với
 * {@code enable_seqscan = off}, nếu planner vẫn phải chọn Seq Scan thì không có chỉ mục nào phục vụ được truy vấn đó.
 * Bảng gần như rỗng nên test không dựa vào thống kê; số liệu thật nằm trong
 * {@code docs/db-tuning/explain-analyze.sql}.</li>
 * </ul>
 * Dựng một database tạm riêng, giống {@link FlywaySeedOnPostgresTest}.
 */
@SpringBootTest
class Sprint3IntegrityAndIndexTest {

	private static String adminUrl;

	private static String user;

	private static String password;

	private static String tempDb;

	private static String tempUrl;

	@Value("${spring.datasource.url}")
	private String url;

	@Value("${spring.datasource.username}")
	private String dbUser;

	@Value("${spring.datasource.password}")
	private String dbPassword;

	private Connection connect() throws SQLException {
		if (tempDb == null) {
			adminUrl = url;
			user = dbUser;
			password = dbPassword;
			String base = url.substring(0, url.lastIndexOf('/') + 1);
			tempDb = "mediq_s3_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
			tempUrl = base + tempDb;
			try (Connection admin = DriverManager.getConnection(adminUrl, user, password);
					Statement st = admin.createStatement()) {
				st.execute("CREATE DATABASE " + tempDb);
			}
			Flyway.configure().dataSource(tempUrl, user, password).locations("classpath:db/migration").load().migrate();
		}
		return DriverManager.getConnection(tempUrl, user, password);
	}

	@AfterAll
	static void drop() throws SQLException {
		if (tempDb != null) {
			try (Connection admin = DriverManager.getConnection(adminUrl, user, password);
					Statement st = admin.createStatement()) {
				st.execute("DROP DATABASE IF EXISTS " + tempDb + " WITH (FORCE)");
			}
			tempDb = null;
		}
	}

	@Test
	void auditLogsAndRevisionsRefuseEveryMutation() throws SQLException {
		UUID editor = UUID.randomUUID();
		UUID target = UUID.randomUUID();
		try (Connection c = connect(); Statement st = c.createStatement()) {
			st.execute("INSERT INTO accounts (id, email, username, display_name, password_hash, email_verified, role) "
					+ "VALUES ('" + editor + "', '" + editor + "@example.test', 'immut." + editor
					+ "', 'Immutability user', 'unused-test-hash', true, 'NORMAL_USER')");
			st.execute("INSERT INTO audit_logs (actor_id, action, target_type, target_id) VALUES ('" + editor
					+ "', 'TEST_ACTION', 'TEST_TARGET', '" + target + "')");
			st.execute("INSERT INTO revisions (editor_id, content_type, content_id, number, body_snapshot) VALUES ('"
					+ editor + "', 'COMMENT', '" + target + "', 1, 'nội dung gốc')");

			for (String table : new String[] { "audit_logs", "revisions" }) {
				String update = table.equals("audit_logs") ? "UPDATE audit_logs SET action = 'CHANGED'"
						: "UPDATE revisions SET body_snapshot = 'đã sửa'";
				for (String sql : new String[] { update, "DELETE FROM " + table, "TRUNCATE " + table }) {
					assertThatThrownBy(() -> st.execute(sql)).as(sql)
						.isInstanceOfSatisfying(SQLException.class, ex -> {
							assertThat(ex.getSQLState()).isEqualTo("23000");
							assertThat(ex.getMessage()).contains("append-only");
						});
				}
			}
			assertThat(count(st, "SELECT count(*) FROM audit_logs WHERE action = 'TEST_ACTION'")).isEqualTo(1);
			assertThat(count(st, "SELECT count(*) FROM revisions WHERE body_snapshot = 'nội dung gốc'")).isEqualTo(1);
		}
	}

	@Test
	void cursorFeedsAdminQueueAndSearchesUseAnIndex() throws SQLException {
		String cursor = "(created_at, id) < (now(), '" + UUID.randomUUID() + "')";
		String[][] cases = {
				{ "questions", "idx_questions_feed",
						"SELECT id FROM questions WHERE deleted_at IS NULL AND " + cursor
								+ " ORDER BY created_at DESC, id DESC LIMIT 21" },
				{ "articles", "idx_articles_feed",
						"SELECT id FROM articles WHERE deleted_at IS NULL AND " + cursor
								+ " ORDER BY created_at DESC, id DESC LIMIT 21" },
				{ "articles", "idx_articles_author_feed",
						"SELECT id FROM articles WHERE author_id = '" + UUID.randomUUID()
								+ "' AND deleted_at IS NULL AND " + cursor + " ORDER BY created_at DESC, id DESC LIMIT 21" },
				{ "doctor_verifications", "idx_doctor_verifications_status_submitted",
						"SELECT id FROM doctor_verifications WHERE status = 'PENDING' "
								+ "ORDER BY submitted_at DESC, id DESC LIMIT 20" },
				{ "notifications", "idx_notifications_recipient_feed",
						"SELECT id FROM notifications WHERE recipient_id = '" + UUID.randomUUID() + "' AND " + cursor
								+ " ORDER BY created_at DESC, id DESC LIMIT 21" },
				{ "questions", "idx_questions_search_vector",
						// Same shape as the UNION branch of QuestionRepository.search: the deleted_at filter is in the outer
						// query, and adding it here would make the partial idx_questions_feed a competitor.
						"SELECT id FROM questions WHERE search_vector "
								+ "@@ websearch_to_tsquery('simple', fn_unaccent_immutable('tim mach'))" },
				{ "articles", "idx_articles_title_trgm",
						"SELECT id FROM articles WHERE fn_unaccent_immutable(lower(title)) LIKE '%tim mach%'" },
				{ "accounts", "idx_accounts_display_name_trgm",
						"SELECT id FROM accounts WHERE deleted_at IS NULL "
								+ "AND fn_unaccent_immutable(lower(display_name)) LIKE '%bac si%'" },
				{ "accounts", "idx_accounts_username_trgm",
						"SELECT id FROM accounts WHERE deleted_at IS NULL "
								+ "AND fn_unaccent_immutable(lower(username)) LIKE '%bacsi%'" },
				{ "audit_logs", "idx_audit_logs_target",
						"SELECT id FROM audit_logs WHERE target_type = 'DOCTOR_VERIFICATION' AND target_id = '"
								+ UUID.randomUUID() + "' ORDER BY created_at DESC LIMIT 20" } };
		try (Connection c = connect(); Statement st = c.createStatement()) {
			// Bảng rỗng làm planner chọn partial index khác, nên cần dữ liệu và thống kê cho accounts.
			st.execute("INSERT INTO accounts (id, email, username, display_name, password_hash, email_verified, role) "
					+ "SELECT gen_random_uuid(), 's' || g || '@example.test', 'seed' || g, 'Người dùng ' || g, 'x', true, "
					+ "'NORMAL_USER' FROM generate_series(1, 5000) g");
			st.execute("VACUUM ANALYZE accounts");
			st.execute("SET enable_seqscan = off");
			for (String[] test : cases) {
				// On a nearly empty table the planner may prefer any index to a GIN one, so for the GIN indexes only
				// bitmap scans stay allowed: the plan can then only be this index or a (disabled) Seq Scan.
				boolean gin = test[1].contains("trgm") || test[1].contains("search_vector");
				st.execute("SET enable_indexscan = " + (gin ? "off" : "on"));
				st.execute("SET enable_indexonlyscan = " + (gin ? "off" : "on"));
				String plan = plan(st, test[2]);
				assertThat(plan).as("plan of: " + test[2]).doesNotContain("Seq Scan on " + test[0]);
				assertThat(plan).as("plan of: " + test[2]).contains(test[1]);
			}
		}
	}

	private static String plan(Statement st, String sql) throws SQLException {
		StringBuilder out = new StringBuilder();
		try (ResultSet rs = st.executeQuery("EXPLAIN " + sql)) {
			while (rs.next()) {
				out.append(rs.getString(1)).append('\n');
			}
		}
		return out.toString();
	}

	private static long count(Statement st, String sql) throws SQLException {
		try (ResultSet rs = st.executeQuery(sql)) {
			rs.next();
			return rs.getLong(1);
		}
	}

}
