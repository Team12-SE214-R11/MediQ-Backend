package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.mediq.audit.AuditLogRepository;
import com.mediq.audit.entity.AuditLog;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.entity.Report;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Checks, on PostgreSQL 16 with the Flyway V1 schema, the two database effects the account-deletion participants
 * rely on (UC-USR-004 steps 6 and 7): closing open reports against an account, and the append-only audit record.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class AccountDeletionReportsAndAuditTest {

	private static final String NOTE = "Account đã bị xoá";

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private ReportRepository reports;

	@Autowired
	private AuditLogRepository auditLogs;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private JdbcTemplate sql;

	@Test
	void resolvesOnlyOpenReportsThatTargetTheAccount() {
		UUID victim = insertAccount();
		UUID other = insertAccount();
		UUID pending = insertReport(insertAccount(), "ACCOUNT", victim, "PENDING");
		UUID reviewing = insertReport(insertAccount(), "ACCOUNT", victim, "REVIEWING");
		UUID alreadyResolved = insertReport(insertAccount(), "ACCOUNT", victim, "RESOLVED");
		UUID rejected = insertReport(insertAccount(), "ACCOUNT", victim, "REJECTED");
		UUID againstOther = insertReport(insertAccount(), "ACCOUNT", other, "PENDING");
		// Same UUID but a different target type: a report on content must not be touched.
		UUID againstContent = insertReport(insertAccount(), "ARTICLE", victim, "PENDING");
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		entityManager.clear();

		int resolved = reports.resolveOpenAgainstAccount(victim, NOTE, now);
		entityManager.clear();

		assertThat(resolved).isEqualTo(2);
		for (UUID id : new UUID[] { pending, reviewing }) {
			Report report = reports.findById(id).orElseThrow();
			assertThat(report.getStatus()).isEqualTo(Report.Status.RESOLVED);
			assertThat(report.getResolutionNote()).isEqualTo(NOTE);
			assertThat(report.getReviewedAt()).isEqualTo(now);
			assertThat(report.getHandledBy()).isNull();
		}
		assertThat(reports.findById(alreadyResolved).orElseThrow().getResolutionNote()).isEqualTo("handled by admin");
		assertThat(reports.findById(rejected).orElseThrow().getStatus()).isEqualTo(Report.Status.REJECTED);
		assertThat(reports.findById(againstOther).orElseThrow().getStatus()).isEqualTo(Report.Status.PENDING);
		assertThat(reports.findById(againstContent).orElseThrow().getStatus()).isEqualTo(Report.Status.PENDING);
	}

	@Test
	void auditRowKeepsOnlyInternalIdsAndCannotBeChanged() {
		UUID account = insertAccount();

		AuditLog saved = auditLogs.saveAndFlush(new AuditLog(account, "ACCOUNT_SELF_DELETED", "ACCOUNT", account));
		entityManager.clear();

		AuditLog stored = auditLogs.findById(saved.getId()).orElseThrow();
		assertThat(stored.getActorId()).isEqualTo(account);
		assertThat(stored.getAction()).isEqualTo("ACCOUNT_SELF_DELETED");
		assertThat(stored.getTargetType()).isEqualTo("ACCOUNT");
		assertThat(stored.getTargetId()).isEqualTo(account);
		assertThat(stored.getMetadata()).isEmpty();
		assertThat(stored.getCreatedAt()).isNotNull();
		assertThatThrownBy(() -> sql.update("update audit_logs set action = 'X' where id = ?", saved.getId()))
				.isInstanceOf(DataAccessException.class);
	}

	private UUID insertAccount() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "fixture." + id);
		return id;
	}

	private UUID insertReport(UUID reporter, String targetType, UUID targetId, String status) {
		UUID id = UUID.randomUUID();
		boolean reviewed = !"PENDING".equals(status);
		sql.update("""
				insert into reports (id, reporter_id, target_type, target_id, reason, status, resolution_note, reviewed_at)
				values (?, ?, ?, ?, 'Example reason', ?, ?, ?)
				""", id, reporter, targetType, targetId, status, "RESOLVED".equals(status) ? "handled by admin" : null,
				reviewed ? OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC) : null);
		return id;
	}

}
