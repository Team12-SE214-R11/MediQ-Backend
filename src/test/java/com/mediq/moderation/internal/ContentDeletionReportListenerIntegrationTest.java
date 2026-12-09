package com.mediq.moderation.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Revision;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class ContentDeletionReportListenerIntegrationTest {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private JdbcTemplate sql;

	private final List<String> audited = new ArrayList<>();

	private ContentDeletionReportListener listener() {
		AuditLogService recorder = (actorId, action, targetType, targetId) -> audited.add(action + ":" + targetType);
		return new ContentDeletionReportListener(JdbcClient.create(sql), recorder);
	}

	@Test
	void openReportsAreResolvedAndEachPartyIsToldOnce() {
		UUID owner = insertAccount();
		UUID reporterA = insertAccount();
		UUID reporterB = insertAccount();
		UUID questionId = UUID.randomUUID();
		sql.update("insert into questions (id, author_id, title, body) values (?, ?, 'Đau bụng', 'Nội dung')",
				questionId, owner);
		insertReport(reporterA, questionId, "PENDING");
		insertReport(reporterB, questionId, "REVIEWING");

		listener().onContentDeleted(new ContentDeletedEvent(Revision.ContentType.QUESTION, questionId, owner,
				DeleteReason.USER_DELETED));

		assertThat(sql.queryForList("select status from reports where target_id = ?", String.class, questionId))
			.containsOnly("RESOLVED");
		assertThat(sql.queryForObject(
				"select count(*) from notifications where type = 'REPORT_RESOLVED' and related_id = ?", Integer.class,
				questionId)).isEqualTo(2);
		assertThat(sql.queryForObject("""
				select count(*) from notifications
				where type = 'REPORT_AGAINST_YOU_RESOLVED' and recipient_id = ? and actor_id is null
				""", Integer.class, owner)).isEqualTo(1);
		assertThat(audited).containsExactly("REPORT_RESOLVED:REPORT", "REPORT_RESOLVED:REPORT");
	}

	@Test
	void anAdminRemovalOrAContentWithoutOpenReportsChangesNothing() {
		UUID owner = insertAccount();
		UUID questionId = UUID.randomUUID();
		sql.update("insert into questions (id, author_id, title, body) values (?, ?, 'Đau bụng', 'Nội dung')",
				questionId, owner);
		insertReport(insertAccount(), questionId, "PENDING");

		listener().onContentDeleted(new ContentDeletedEvent(Revision.ContentType.QUESTION, questionId, owner,
				DeleteReason.ADMIN_REMOVED));
		assertThat(sql.queryForObject("select status from reports where target_id = ?", String.class, questionId))
			.isEqualTo("PENDING");

		listener().onContentDeleted(new ContentDeletedEvent(Revision.ContentType.ARTICLE, UUID.randomUUID(), owner,
				DeleteReason.USER_DELETED));
		assertThat(sql.queryForObject("select count(*) from notifications", Integer.class)).isZero();
	}

	private UUID insertAccount() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "fixture." + id);
		return id;
	}

	private void insertReport(UUID reporterId, UUID targetId, String status) {
		sql.update("""
				insert into reports (reporter_id, target_type, target_id, reason, status, reviewed_at)
				values (?, 'QUESTION', ?, 'Nội dung sai sự thật', ?, case when ? = 'PENDING' then null else now() end)
				""", reporterId, targetId, status, status);
	}

}
