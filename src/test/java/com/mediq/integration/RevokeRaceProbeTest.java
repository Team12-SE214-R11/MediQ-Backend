package com.mediq.integration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifies that a concurrent password reset (or suspension) landing between a cache-miss DB read and the filter's
 * cache write is never overwritten by the stale active state (NFR-04.6).
 */
@SpringBootTest
@AutoConfigureMockMvc
class RevokeRaceProbeTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JwtTokenProvider tokens;

	@Autowired
	private UserAccountService users;

	@Autowired
	private AccountRepository accounts;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@MockitoSpyBean
	private AccountRevocationLookup lookup;

	private final List<UUID> createdAccountIds = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		for (UUID id : createdAccountIds) {
			redisTemplate.delete("mediq:token_valid_after:" + id);
			jdbcTemplate.update("UPDATE accounts SET status = 'DELETED' WHERE id = ?", id);
		}
		createdAccountIds.clear();
	}

	@Test
	void oldTokenStaysRejectedWhenPasswordResetLandsDuringACacheMiss() throws Exception {
		String name = "race" + UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser(name + "@example.test", name, "Race", "hash",
				Instant.now().minusSeconds(60));
		account.markEmailVerified();
		UUID id = accounts.saveAndFlush(account).getId();
		createdAccountIds.add(id);

		String token = tokens.issueAccessToken(id, Role.NORMAL_USER, "ACTIVE").token();
		AtomicBoolean once = new AtomicBoolean();
		// The request reads the old row, then the reset commits before the request writes the cache.
		doAnswer(call -> {
			Object old = call.callRealMethod();
			if (once.compareAndSet(false, true)) {
				users.updatePasswordHash(id, "new-hash", true, true);
			}
			return old;
		}).when(lookup).findAuthState(any());

		mvc.perform(get("/api/v1/race-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
		mvc.perform(get("/api/v1/race-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

}
