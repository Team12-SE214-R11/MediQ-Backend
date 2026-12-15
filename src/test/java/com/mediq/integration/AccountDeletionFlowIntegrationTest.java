package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.mediq.user.entity.Account;
import com.mediq.user.AccountDeletionParticipant;
import com.mediq.user.AccountDeletionService;
import com.mediq.user.AccountRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * The whole {@code deleteOwnAccount} flow on real PostgreSQL (issue #40): one audit row and closed reports on
 * success, and everything rolled back when a participant fails. {@code audit_logs} is append-only, so the audit row of
 * the success case stays behind; it is keyed by a fresh account id, so reruns do not collide.
 */
@SpringBootTest
@Import(AccountDeletionFlowIntegrationTest.FailingParticipantConfig.class)
class AccountDeletionFlowIntegrationTest {

	private static final String PASSWORD = "MediQ2026!";

	@Autowired
	private AccountDeletionService deletionService;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate sql;

	private static final AtomicBoolean FAIL = new AtomicBoolean();

	private final List<UUID> reportIds = new ArrayList<>();

	private final List<UUID> accountIds = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		FAIL.set(false);
		reportIds.forEach(id -> {
			sql.update("DELETE FROM notifications WHERE event_id = ?", id);
			sql.update("DELETE FROM reports WHERE id = ?", id);
		});
		sql.execute("ALTER TABLE accounts DISABLE TRIGGER trg_accounts_guard");
		try {
			// Accounts that were deleted keep their audit row (actor FK), so only the untouched ones can go.
			for (UUID id : accountIds) {
				if (sql.queryForObject("select count(*) from audit_logs where actor_id = ?", Integer.class, id) == 0) {
					sql.update("DELETE FROM refresh_tokens WHERE account_id = ?", id);
					sql.update("DELETE FROM accounts WHERE id = ?", id);
				}
			}
		}
		finally {
			sql.execute("ALTER TABLE accounts ENABLE TRIGGER trg_accounts_guard");
		}
	}

	@Test
	void deletingAnAccountClosesOpenReportsAndWritesExactlyOneAuditRow() {
		UUID victim = createUser();
		UUID reporter = createUser();
		UUID report = insertReport(reporter, victim);

		deletionService.deleteOwnAccount(victim, PASSWORD);

		assertThat(sql.queryForObject("select status from accounts where id = ?", String.class, victim))
			.isEqualTo("DELETED");
		assertThat(sql.queryForObject("select status from reports where id = ?", String.class, report))
			.isEqualTo("RESOLVED");
		assertThat(sql.queryForObject("select resolution_note from reports where id = ?", String.class, report))
			.isEqualTo("Account đã bị xoá");
		assertThat(sql.queryForMap("select * from notifications where related_id = ?", victim))
			.containsEntry("event_id", report).containsEntry("recipient_id", reporter).containsEntry("actor_id", null)
			.containsEntry("type", "REPORT_RESOLVED").containsEntry("related_type", "ACCOUNT");
		assertThat(sql.queryForObject("select count(*) from audit_logs where target_id = ?", Integer.class, victim))
			.isEqualTo(1);
		assertThat(sql.queryForMap("select actor_id, action, target_type from audit_logs where target_id = ?", victim))
			.containsEntry("actor_id", victim)
			.containsEntry("action", "ACCOUNT_SELF_DELETED")
			.containsEntry("target_type", "ACCOUNT");
	}

	@Test
	void aFailingParticipantRollsBackTheDeletionTheReportsAndTheAudit() {
		UUID victim = createUser();
		UUID report = insertReport(createUser(), victim);
		FAIL.set(true);

		assertThatThrownBy(() -> deletionService.deleteOwnAccount(victim, PASSWORD))
			.isInstanceOf(IllegalStateException.class);

		assertThat(sql.queryForObject("select status from accounts where id = ?", String.class, victim))
			.isEqualTo("ACTIVE");
		assertThat(sql.queryForObject("select status from reports where id = ?", String.class, report))
			.isEqualTo("PENDING");
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ?", Integer.class, victim))
			.isZero();
		assertThat(sql.queryForObject("select count(*) from audit_logs where target_id = ?", Integer.class, victim))
			.isZero();
	}

	/** Runs last, after the account is anonymised, the reports are closed and the audit row is written. */
	@TestConfiguration
	static class FailingParticipantConfig {

		@Bean
		@Order(Ordered.LOWEST_PRECEDENCE)
		AccountDeletionParticipant failingParticipant() {
			return (accountId, now) -> {
				if (FAIL.get()) {
					throw new IllegalStateException("participant down");
				}
			};
		}

	}

	private UUID createUser() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("flow.it." + suffix + "@example.test", "flow_it_" + suffix,
				"Flow Tester", passwordEncoder.encode(PASSWORD), Instant.now());
		account.markEmailVerified();
		UUID id = accountRepository.saveAndFlush(account).getId();
		accountIds.add(id);
		return id;
	}

	private UUID insertReport(UUID reporter, UUID target) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into reports (id, reporter_id, target_type, target_id, reason, status)
				values (?, ?, 'ACCOUNT', ?, 'Example reason', 'PENDING')
				""", id, reporter, target);
		reportIds.add(id);
		return id;
	}

}
