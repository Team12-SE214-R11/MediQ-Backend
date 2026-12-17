package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.AccountRepository;
import com.mediq.user.UserAccountService;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Integration test against real PostgreSQL and Redis verifying JWT revocation via Redis blacklist/cutoff as well
 * as DB fallback when Redis keys are absent (suspended, deleted, or missing accounts).
 */
@SpringBootTest
@AutoConfigureMockMvc
class RedisTokenBlacklistIntegrationTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private TokenRevocationStore tokenRevocationStore;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private UserAccountService userAccountService;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private StringRedisTemplate redisTemplate;

	private final List<String> createdKeys = new ArrayList<>();
	private final List<UUID> createdAccountIds = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		if (!createdKeys.isEmpty()) {
			redisTemplate.delete(createdKeys);
			createdKeys.clear();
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
	void blacklistedAccessTokenIsRejectedImmediatelyWithTokenRevokedAndHasPositiveTtl() throws Exception {
		UUID userId = createActiveAccount().getId();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		String redisKey = "mediq:blacklist:jti:" + issued.jti();
		createdKeys.add(redisKey);

		// Before revocation: Bearer token passes security filters (unknown probe path yields 404 from MVC).
		mvc.perform(get("/api/v1/integration-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isNotFound());

		// Negative-cache "NONE" in mediq:token_valid_after:{id} is populated after first request.
		String tokenValidAfterKey = "mediq:token_valid_after:" + userId;
		assertThat(redisTemplate.opsForValue().get(tokenValidAfterKey)).isEqualTo("NONE|NORMAL_USER");
		assertThat(redisTemplate.getExpire(tokenValidAfterKey)).isNotNull().isPositive()
			.isLessThanOrEqualTo(Duration.ofMinutes(15).toSeconds());

		// Simulate logout: blacklist JTI in real Redis with remaining lifetime.
		tokenRevocationStore.blacklistAccessToken(issued.jti(), issued.expiresAt());

		Long ttlSeconds = redisTemplate.getExpire(redisKey);
		assertThat(ttlSeconds).isNotNull().isPositive().isLessThanOrEqualTo(Duration.ofMinutes(15).toSeconds());

		// After revocation: JwtBlacklistFilter blocks immediately with 401 TOKEN_REVOKED.
		mvc.perform(get("/api/v1/integration-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

	@Test
	void accountRevocationInRedisBlocksExistingTokensImmediately() throws Exception {
		UUID userId = createActiveAccount().getId();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.VERIFIED_DOCTOR,
				"ACTIVE");
		String redisKey = "mediq:token_valid_after:" + userId;
		createdKeys.add(redisKey);

		tokenRevocationStore.cacheAuthState(userId,
				new com.mediq.security.AccountRevocationLookup.AccountAuthState(true, Instant.now(),
						com.mediq.security.Role.NORMAL_USER));

		mvc.perform(get("/api/v1/integration-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

	@Test
	void dbFallbackRejectsSuspendedAccountEvenWhenRedisHasNoRevocationEntry() throws Exception {
		UUID userId = createActiveAccount().getId();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");

		userAccountService.suspendAccount(userId, Instant.now().plus(Duration.ofDays(1)), "Violation");
		String key = "mediq:token_valid_after:" + userId;
		assertThat(redisTemplate.hasKey(key)).isTrue();

		// Simulate Redis cache miss by deleting only this test account's key.
		redisTemplate.delete(key);
		assertThat(redisTemplate.hasKey(key)).isFalse();

		// The session ends with the reason, read from the database; the end is the one the suspension was given.
		mvc.perform(get("/api/v1/integration-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"))
			.andExpect(jsonPath("$.details.reason").value("ACCOUNT_SUSPENDED"))
			.andExpect(jsonPath("$.details.suspendedUntil").isNotEmpty());

		// Cache miss reads DB and repopulates mediq:token_valid_after:{id} in Redis.
		assertThat(redisTemplate.opsForValue().get(key)).startsWith("INACTIVE");
	}

	@Test
	void dbFallbackRejectsDeletedAccountAndMissingAccountEvenWhenRedisIsEmpty() throws Exception {
		UUID deletedUserId = createActiveAccount().getId();
		JwtTokenProvider.IssuedAccessToken deletedToken = jwtTokenProvider.issueAccessToken(deletedUserId,
				Role.NORMAL_USER, "ACTIVE");
		jdbcTemplate.update("UPDATE accounts SET status = 'DELETED' WHERE id = ?", deletedUserId);
		redisTemplate.delete("mediq:token_valid_after:" + deletedUserId);

		mvc.perform(get("/api/v1/integration-probe")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + deletedToken.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"))
			.andExpect(jsonPath("$.details").value(org.hamcrest.Matchers.nullValue()));

		UUID unknownUserId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken unknownToken = jwtTokenProvider.issueAccessToken(unknownUserId,
				Role.NORMAL_USER, "ACTIVE");
		createdKeys.add("mediq:token_valid_after:" + unknownUserId);

		mvc.perform(get("/api/v1/integration-probe")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + unknownToken.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

	private Account createActiveAccount() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("rev.it." + suffix + "@example.test", "rev_it_" + suffix,
				"Revocation Tester", "hash", Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		createdAccountIds.add(saved.getId());
		createdKeys.add("mediq:token_valid_after:" + saved.getId());
		return saved;
	}

}
