package com.mediq.audit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditActorLookup;
import com.mediq.audit.AuditEntry;
import com.mediq.audit.AuditLogService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The audit trail against real PostgreSQL: metadata survives as JSONB and the newest rows come back first. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Import({ AuditLogServiceImpl.class, AuditLogServiceImplIntegrationTest.TestConfig.class })
@Testcontainers
class AuditLogServiceImplIntegrationTest {

	@TestConfiguration
	static class TestConfig {
		@Bean
		Clock clock() {
			return Clock.systemUTC();
		}
	}

	@MockitoBean
	private AuditActorLookup auditActorLookup;

	private static final String ACTION = "DOCTOR_PROFILE_VISIBILITY_CHANGED";

	private static final String TARGET = "DOCTOR_PROFILE";

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private AuditLogService auditLog;

	@Autowired
	private JdbcTemplate sql;

	/** {@code audit_logs.actor_id} is a foreign key, so an actor has to be a real account. */
	private UUID account() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "audit." + id);
		return id;
	}

	private void row(UUID actor, String action, String targetType, UUID target, String metadataJson, String at) {
		sql.update("""
				insert into audit_logs (actor_id, action, target_type, target_id, metadata, created_at)
				values (?, ?, ?, ?, ?::jsonb, ?::timestamptz)
				""", actor, action, targetType, target, metadataJson, at);
	}

	@Test
	void metadataIsStoredAsJsonAndReadBack() {
		UUID actor = account();
		UUID target = UUID.randomUUID();

		auditLog.record(actor, ACTION, TARGET, target,
				Map.of("hidden", false, "consentVersion", "v1.1", "consentedAt", "2026-12-10T08:00:00Z"));

		assertThat(sql.queryForObject("select metadata::text from audit_logs where target_id = ?", String.class,
				target)).contains("\"hidden\": false").contains("\"consentVersion\": \"v1.1\"");
		assertThat(auditLog.findRecent(actor, ACTION, TARGET, target, 5)).singleElement().satisfies(entry -> {
			assertThat(entry.metadata()).containsEntry("hidden", false).containsEntry("consentVersion", "v1.1");
			assertThat(entry.createdAt()).isNotNull();
		});
	}

	@Test
	void theOldFourArgumentRecordStillWritesAnEmptyObject() {
		UUID target = UUID.randomUUID();

		auditLog.record(null, "SOMETHING_HAPPENED", "ACCOUNT", target);

		assertThat(sql.queryForObject("select metadata::text from audit_logs where target_id = ?", String.class,
				target)).isEqualTo("{}");
	}

	@Test
	void theNewestRowsComeFirstAndOnlyOfThatActorActionAndTarget() {
		UUID actor = account();
		UUID target = UUID.randomUUID();
		row(actor, ACTION, TARGET, target, "{\"n\": 1}", "2026-12-01T00:00:00Z");
		row(actor, ACTION, TARGET, target, "{\"n\": 3}", "2026-12-03T00:00:00Z");
		row(actor, ACTION, TARGET, target, "{\"n\": 2}", "2026-12-02T00:00:00Z");
		row(account(), ACTION, TARGET, target, "{\"n\": 9}", "2026-12-09T00:00:00Z");
		row(actor, "OTHER_ACTION", TARGET, target, "{\"n\": 9}", "2026-12-09T00:00:00Z");
		row(actor, ACTION, "OTHER_TARGET", target, "{\"n\": 9}", "2026-12-09T00:00:00Z");
		row(actor, ACTION, TARGET, UUID.randomUUID(), "{\"n\": 9}", "2026-12-09T00:00:00Z");

		List<AuditEntry> all = auditLog.findRecent(actor, ACTION, TARGET, target, 10);
		List<AuditEntry> two = auditLog.findRecent(actor, ACTION, TARGET, target, 2);

		assertThat(all).extracting(entry -> entry.metadata().get("n")).containsExactly(3, 2, 1);
		assertThat(two).extracting(entry -> entry.metadata().get("n")).containsExactly(3, 2);
		assertThat(all.get(0).createdAt()).isEqualTo(Instant.parse("2026-12-03T00:00:00Z"));
	}

	@Test
	void aTargetWithoutRowsGivesAnEmptyList() {
		assertThat(auditLog.findRecent(UUID.randomUUID(), ACTION, TARGET, UUID.randomUUID(), 5)).isEmpty();
	}

}
