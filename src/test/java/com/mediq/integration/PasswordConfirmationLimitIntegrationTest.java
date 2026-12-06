package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.user.entity.Account;
import com.mediq.user.AccountDeletionService;
import com.mediq.user.AccountRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Real PostgreSQL and Redis (issue #38): wrong current passwords on {@code PUT /auth/password} and
 * {@code DELETE /users/me} share one per-account counter, the sixth attempt gets 429 with Retry-After even with the
 * right password, parallel attempts are counted one by one, and the sign-in lock columns stay untouched.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PasswordConfirmationLimitIntegrationTest {

	private static final String ORIGIN = "http://localhost:5173";
	private static final String PASSWORD = "MediQ2026!";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private AccountDeletionService deletionService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate sql;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private JsonMapper jsonMapper;

	private final List<UUID> accountIds = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		for (UUID id : accountIds) {
			redis.delete("mediq:rate:password-confirm:" + id);
			sql.update("DELETE FROM refresh_tokens WHERE account_id = ?", id);
		}
		sql.execute("ALTER TABLE accounts DISABLE TRIGGER trg_accounts_guard");
		try {
			for (UUID id : accountIds) {
				sql.update("DELETE FROM accounts WHERE id = ?", id);
			}
		}
		finally {
			sql.execute("ALTER TABLE accounts ENABLE TRIGGER trg_accounts_guard");
		}
	}

	@Test
	void changePasswordAndDeleteAccountShareOneCounterAndTheSixthAttemptIs429() throws Exception {
		Account account = createVerifiedUser();
		Session session = login(account);

		for (int attempt = 1; attempt <= 3; attempt++) {
			changePassword(session, "WrongPassword1!").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("INVALID_PASSWORD"));
		}
		for (int attempt = 1; attempt <= 2; attempt++) {
			deleteAccount(session, "WrongPassword1!").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("INVALID_PASSWORD"));
		}

		// The sixth attempt is refused on either endpoint, even with the right password.
		changePassword(session, PASSWORD).andExpect(status().isTooManyRequests())
			.andExpect(header().string(HttpHeaders.RETRY_AFTER, matchesPattern("\\d+")))
			.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
			.andExpect(jsonPath("$.details.retryAfterSeconds").isNumber());
		deleteAccount(session, PASSWORD).andExpect(status().isTooManyRequests())
			.andExpect(header().string(HttpHeaders.RETRY_AFTER, matchesPattern("\\d+")));

		assertThat(redis.getExpire("mediq:rate:password-confirm:" + account.getId())).isBetween(1L, 900L);
		assertThat(sql.queryForObject("select status from accounts where id = ?", String.class, account.getId()))
			.isEqualTo("ACTIVE");
		assertThat(sql.queryForObject("select failed_login_count from accounts where id = ?", Integer.class,
				account.getId()))
			.isZero();
		assertThat(sql.queryForObject("select locked_until is null from accounts where id = ?", Boolean.class,
				account.getId()))
			.isTrue();
		// Signing in is not affected by the limiter.
		login(account);
	}

	@Test
	void theRightPasswordClearsTheCounter() throws Exception {
		Account account = createVerifiedUser();
		Session session = login(account);
		for (int attempt = 1; attempt <= 4; attempt++) {
			changePassword(session, "WrongPassword1!").andExpect(status().isForbidden());
		}

		changePassword(session, PASSWORD, "MediQ2026!Other").andExpect(status().isNoContent());

		assertThat(redis.hasKey("mediq:rate:password-confirm:" + account.getId())).isFalse();
	}

	@Test
	void parallelWrongAttemptsAreCountedOneByOne() throws Exception {
		Account account = createVerifiedUser();
		int parallel = 12;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(parallel);
		try {
			List<Future<String>> results = new ArrayList<>();
			for (int i = 0; i < parallel; i++) {
				Callable<String> attempt = () -> {
					start.await();
					try {
						deletionService.deleteOwnAccount(account.getId(), "WrongPassword1!");
						return "DELETED";
					}
					catch (AppException ex) {
						return ex.getErrorCode().name();
					}
				};
				results.add(pool.submit(attempt));
			}
			start.countDown();
			List<String> outcomes = new ArrayList<>();
			for (Future<String> result : results) {
				outcomes.add(result.get());
			}

			assertThat(outcomes.stream().filter("INVALID_PASSWORD"::equals)).hasSize(5);
			assertThat(outcomes.stream().filter(CommonErrorCode.TOO_MANY_REQUESTS.name()::equals)).hasSize(7);
		}
		finally {
			pool.shutdownNow();
		}
	}

	private org.springframework.test.web.servlet.ResultActions changePassword(Session session, String current)
			throws Exception {
		return changePassword(session, current, "MediQ2026!New");
	}

	private org.springframework.test.web.servlet.ResultActions changePassword(Session session, String current,
			String next) throws Exception {
		return mvc.perform(put("/api/v1/auth/password").header(HttpHeaders.ORIGIN, ORIGIN)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
			.cookie(new Cookie("refreshToken", session.refreshToken()))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"currentPassword\": \"%s\", \"newPassword\": \"%s\"}".formatted(current, next)));
	}

	private org.springframework.test.web.servlet.ResultActions deleteAccount(Session session, String password)
			throws Exception {
		return mvc.perform(delete("/api/v1/users/me").header(HttpHeaders.ORIGIN, ORIGIN)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"password\": \"%s\"}".formatted(password)));
	}

	private Account createVerifiedUser() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("limit.it." + suffix + "@example.test", "limit_it_" + suffix,
				"Limit Tester", passwordEncoder.encode(PASSWORD), Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		accountIds.add(saved.getId());
		return saved;
	}

	private Session login(Account account) throws Exception {
		MvcResult result = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(account.getEmail(), PASSWORD)))
			.andExpect(status().isOk())
			.andReturn();
		String accessToken = jsonMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asString();
		Cookie cookie = result.getResponse().getCookie("refreshToken");
		assertThat(cookie).isNotNull();
		return new Session(accessToken, cookie.getValue());
	}

	private record Session(String accessToken, String refreshToken) {
	}

}
