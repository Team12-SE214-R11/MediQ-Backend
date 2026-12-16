package com.mediq.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Chạy V1 (lược đồ) rồi V1_1 (seed) trên PostgreSQL thật, giống profile "dev", để CI kiểm chứng cột, trigger và
 * ràng buộc của seed (verification, license file, revision...).
 *
 * <p>Test dựng một database tạm riêng rồi xóa đi, nên không đụng database chính mà
 * {@code MediqBackendApplicationTests} đang dùng (nếu dùng chung, thứ tự chạy test sẽ làm lịch sử Flyway lệch nhau).
 * Cần user PostgreSQL có quyền CREATE DATABASE; user của docker-compose (POSTGRES_USER) đã có.
 */
@SpringBootTest
class FlywaySeedOnPostgresTest {

	@Value("${spring.datasource.url}")
	private String url;

	@Value("${spring.datasource.username}")
	private String user;

	@Value("${spring.datasource.password}")
	private String password;

	@Test
	void migrationAndSeedApplyOnRealPostgres() throws SQLException {
		String base = url.substring(0, url.lastIndexOf('/') + 1);
		String tempDb = "mediq_seed_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

		try (Connection admin = DriverManager.getConnection(url, user, password); Statement st = admin.createStatement()) {
			st.execute("CREATE DATABASE " + tempDb);
		}
		try {
			Flyway.configure()
					.dataSource(base + tempDb, user, password)
					.locations("classpath:db/migration", "classpath:db/seed")
					.load()
					.migrate();

			try (Connection c = DriverManager.getConnection(base + tempDb, user, password)) {
				assertThat(strings(c, "SELECT version || ':' || success FROM flyway_schema_history ORDER BY installed_rank"))
						.containsExactly("1:true", "1.1:true", "2:true");

				assertThat(count(c, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' "
						+ "AND table_name <> 'flyway_schema_history'")).isEqualTo(25);

				assertThat(count(c, "SELECT count(*) FROM accounts")).isEqualTo(3);
				assertThat(count(c, "SELECT count(*) FROM accounts WHERE role = 'ADMIN'")).isEqualTo(1);
				assertThat(count(c, "SELECT count(*) FROM tags")).isEqualTo(12);
				assertThat(count(c, "SELECT count(*) FROM questions")).isEqualTo(5);
				assertThat(count(c, "SELECT count(*) FROM articles")).isEqualTo(2);
				assertThat(count(c, "SELECT count(*) FROM comments")).isEqualTo(4);
				assertThat(count(c, "SELECT count(*) FROM revisions")).isEqualTo(11);

				// Huy hiệu bác sĩ (BR-05): role VERIFIED_DOCTOR đi cùng verification APPROVED, license file và doctor profile.
				assertThat(count(c, "SELECT count(*) FROM doctor_verifications WHERE status = 'APPROVED'")).isEqualTo(1);
				assertThat(count(c, "SELECT count(*) FROM license_files")).isEqualTo(1);
				assertThat(count(c, "SELECT count(*) FROM doctor_profiles")).isEqualTo(1);
				assertThat(count(c, "SELECT count(*) FROM accounts a WHERE a.role = 'VERIFIED_DOCTOR' AND EXISTS ("
						+ "SELECT 1 FROM doctor_verifications v WHERE v.account_id = a.id AND v.status = 'APPROVED')"))
						.isEqualTo(1);

				// Cả 3 hash BCrypt khớp mật khẩu demo MediQ@1234.
				assertThat(count(c, "SELECT count(*) FROM accounts WHERE password_hash = crypt('MediQ@1234', password_hash)"))
						.isEqualTo(3);
			}
		} finally {
			try (Connection admin = DriverManager.getConnection(url, user, password); Statement st = admin.createStatement()) {
				st.execute("DROP DATABASE IF EXISTS " + tempDb + " WITH (FORCE)");
			}
		}
	}

	private static long count(Connection c, String sql) throws SQLException {
		try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			rs.next();
			return rs.getLong(1);
		}
	}

	private static List<String> strings(Connection c, String sql) throws SQLException {
		List<String> out = new ArrayList<>();
		try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			while (rs.next()) {
				out.add(rs.getString(1));
			}
		}
		return out;
	}
}
