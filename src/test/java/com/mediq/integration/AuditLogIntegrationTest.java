package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Verifies {@code audit_logs} immutability triggers, BR-29 deleted-actor masking, and {@code GET /admin/audit-logs}
 * against real PostgreSQL and Redis.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuditLogIntegrationTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AuditLogService auditLogService;

	@Autowired
	private TransactionTemplate transactionTemplate;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private StringRedisTemplate redisTemplate;

	private final List<UUID> createdAuditIds = new ArrayList<>();
	private final List<UUID> createdAccountIds = new ArrayList<>();
	private final List<String> createdRedisKeys = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		if (!createdRedisKeys.isEmpty()) {
			redisTemplate.delete(createdRedisKeys);
			createdRedisKeys.clear();
		}
		if (!createdAuditIds.isEmpty()) {
			jdbcTemplate.execute("ALTER TABLE audit_logs DISABLE TRIGGER trg_audit_logs_immutable");
			try {
				for (UUID auditId : createdAuditIds) {
					jdbcTemplate.update("DELETE FROM audit_logs WHERE id = ?", auditId);
				}
			}
			finally {
				jdbcTemplate.execute("ALTER TABLE audit_logs ENABLE TRIGGER trg_audit_logs_immutable");
			}
			createdAuditIds.clear();
		}
		if (!createdAccountIds.isEmpty()) {
			jdbcTemplate.execute("ALTER TABLE accounts DISABLE TRIGGER trg_accounts_guard");
			try {
				for (UUID accountId : createdAccountIds) {
					jdbcTemplate.update("DELETE FROM accounts WHERE id = ?", accountId);
				}
			}
			finally {
				jdbcTemplate.execute("ALTER TABLE accounts ENABLE TRIGGER trg_accounts_guard");
			}
			createdAccountIds.clear();
		}
	}

	@Test
	void listAuditLogsReturnsNewestFirstMasksDeletedActorsAndEnforcesImmutability() throws Exception {
		Account admin = createAccount(Role.ADMIN, false);
		Account deletedActor = createAccount(Role.NORMAL_USER, true);
		UUID targetId = UUID.randomUUID();

		UUID deletedEntryId = transactionTemplate.execute(status -> auditLogService.record(deletedActor.getId(),
				"DELETE_ACCOUNT", "ACCOUNT", deletedActor.getId(), Map.of(), null));
		UUID adminEntryId = transactionTemplate.execute(status -> auditLogService.record(admin.getId(), "SUSPEND",
				"ACCOUNT", targetId, Map.of("days", 7, "reason", "Policy violation"), "127.0.0.1"));
		createdAuditIds.add(deletedEntryId);
		createdAuditIds.add(adminEntryId);

		String adminToken = jwtTokenProvider.issueAccessToken(admin.getId(), Role.ADMIN, "ACTIVE").token();

		mvc.perform(get("/api/v1/admin/audit-logs?page=1&size=20")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].id").value(adminEntryId.toString()))
			.andExpect(jsonPath("$.items[0].actorUsername").value(admin.getUsername()))
			.andExpect(jsonPath("$.items[0].action").value("SUSPEND"))
			.andExpect(jsonPath("$.items[0].ipAddress").doesNotExist())
			.andExpect(jsonPath("$.items[1].id").value(deletedEntryId.toString()))
			.andExpect(jsonPath("$.items[1].actorId").value(deletedActor.getId().toString()))
			.andExpect(jsonPath("$.items[1].actorUsername").isEmpty());

		// Database triggers must reject mutation or deletion on audit_logs (NFR-07.3).
		assertThatThrownBy(() -> jdbcTemplate.update("UPDATE audit_logs SET action = 'TAMPERED' WHERE id = ?",
				adminEntryId))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM audit_logs WHERE id = ?", adminEntryId))
			.isInstanceOf(DataAccessException.class);
		assertThat(jdbcTemplate.queryForObject("SELECT action FROM audit_logs WHERE id = ?", String.class,
				adminEntryId))
			.isEqualTo("SUSPEND");
	}

	private Account createAccount(Role role, boolean deleted) {
		if (role == Role.ADMIN) {
			return accountRepository.findFirstByRoleAndDeletedAtIsNull(Role.ADMIN)
				.orElseGet(() -> persistAccount(Role.ADMIN, false));
		}
		return persistAccount(role, deleted);
	}

	private Account persistAccount(Role role, boolean deleted) {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("usr.audit." + suffix + "@example.test", "usr_audit_" + suffix,
				"User Audit", "hash", Instant.now());
		if (role == Role.ADMIN) {
			ReflectionTestUtils.setField(account, "role", Role.ADMIN);
		}
		account.markEmailVerified();
		if (deleted) {
			account.markDeleted(Instant.now());
		}
		Account saved = accountRepository.saveAndFlush(account);
		createdAccountIds.add(saved.getId());
		createdRedisKeys.add("mediq:token_valid_after:" + saved.getId());
		return saved;
	}

}
