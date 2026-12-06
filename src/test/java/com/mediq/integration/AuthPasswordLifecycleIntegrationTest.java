package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mediq.common.mail.MailAdapter;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Integration test against real PostgreSQL and Redis verifying password recovery (outbox email, lockout clearing,
 * revoking all sessions) and logged-in password change (preserving current session while revoking other sessions).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthPasswordLifecycleIntegrationTest {

	private static final String ORIGIN = "http://localhost:5173";
	private static final Pattern TOKEN_IN_TEXT = Pattern.compile("token=([^&\\s]+)");

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private JsonMapper jsonMapper;

	@MockitoBean
	private MailAdapter mailAdapter;

	private UUID createdAccountId;

	@AfterEach
	void cleanUp() {
		if (createdAccountId != null) {
			redisTemplate.delete(java.util.List.of("mediq:revoked_account:" + createdAccountId,
					"mediq:auth_state:" + createdAccountId));
			jdbcTemplate.update("DELETE FROM email_outbox WHERE account_id = ?", createdAccountId);
			jdbcTemplate.update("DELETE FROM password_reset_tokens WHERE account_id = ?", createdAccountId);
			jdbcTemplate.update("DELETE FROM refresh_tokens WHERE account_id = ?", createdAccountId);
			jdbcTemplate.execute("ALTER TABLE accounts DISABLE TRIGGER trg_accounts_guard");
			try {
				jdbcTemplate.update("DELETE FROM accounts WHERE id = ?", createdAccountId);
			}
			finally {
				jdbcTemplate.execute("ALTER TABLE accounts ENABLE TRIGGER trg_accounts_guard");
			}
			createdAccountId = null;
		}
	}

	@Test
	void forgotAndResetPasswordRevokesAllSessionsClearsLockoutAndConsumesTokenOnce() throws Exception {
		Account account = createVerifiedUser();

		// Log in once to create an active Refresh Token that must be revoked on reset-password.
		MvcResult loginBefore = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "email": "%s", "password": "MediQ2026!" }
					""".formatted(account.getEmail())))
			.andExpect(status().isOk())
			.andReturn();
		String activeAccessToken = extractAccessToken(loginBefore);
		String activeRefreshToken = extractRefreshTokenCookie(loginBefore);

		// Lock account with 5 consecutive failures; forgot/reset password must still work and clear the lock.
		for (int i = 0; i < 5; i++) {
			mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
					{ "email": "%s", "password": "WrongPassword1!" }
					""".formatted(account.getEmail()))).andExpect(status().isUnauthorized());
		}

		mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s" }
				""".formatted(account.getEmail())))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

		String resetToken = awaitResetToken(account.getEmail());

		// Policy violation must not consume the reset token.
		mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "%s", "newPassword": "weak" }
				""".formatted(resetToken))).andExpect(status().isUnprocessableContent());

		mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "%s", "newPassword": "MediQ2026!Reset" }
				""".formatted(resetToken))).andExpect(status().isOk());

		// Reusing the consumed token fails.
		mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "%s", "newPassword": "MediQ2026!Reset2" }
				""".formatted(resetToken)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("RESET_TOKEN_INVALID"));

		// Previously issued Refresh Token and Access Token are revoked (both Redis and DB fallback).
		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
			.cookie(new Cookie("refreshToken", activeRefreshToken)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/auth/passkeys")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + activeAccessToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		redisTemplate.delete(java.util.List.of("mediq:revoked_account:" + account.getId(),
				"mediq:auth_state:" + account.getId()));
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/auth/passkeys")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + activeAccessToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		// Login with old password fails, and login with new password works immediately (lockout cleared).
		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail()))).andExpect(status().isUnauthorized());

		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!Reset" }
				""".formatted(account.getEmail()))).andExpect(status().isOk());
	}

	@Test
	void changePasswordKeepsCurrentSessionAndRevokesOtherSessions() throws Exception {
		Account account = createVerifiedUser();

		MvcResult session1 = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail())))
			.andExpect(status().isOk())
			.andReturn();
		String access1 = extractAccessToken(session1);
		String refresh1 = extractRefreshTokenCookie(session1);

		MvcResult session2 = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail())))
			.andExpect(status().isOk())
			.andReturn();
		String refresh2 = extractRefreshTokenCookie(session2);

		mvc.perform(put("/api/v1/auth/password").header(HttpHeaders.ORIGIN, ORIGIN)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + access1)
			.cookie(new Cookie("refreshToken", refresh1))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "currentPassword": "MediQ2026!", "newPassword": "MediQ2026!Changed" }
					"""))
			.andExpect(status().isNoContent())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

		// Other session is revoked.
		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
			.cookie(new Cookie("refreshToken", refresh2)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		// Current session remains active (both Access Token and Refresh Token rotation).
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/auth/passkeys")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + access1))
			.andExpect(status().isOk());

		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
			.cookie(new Cookie("refreshToken", refresh1)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accessToken").isNotEmpty());

		// New password is required for future logins.
		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!Changed" }
				""".formatted(account.getEmail()))).andExpect(status().isOk());
	}

	private Account createVerifiedUser() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("pwd.it." + suffix + "@example.test", "pwd_it_" + suffix,
				"Password Tester", passwordEncoder.encode("MediQ2026!"), Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		createdAccountId = saved.getId();
		return saved;
	}

	private String awaitResetToken(String expectedEmail) throws InterruptedException {
		ArgumentCaptor<String> toCaptor = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
		long deadline = System.currentTimeMillis() + 5_000;
		while (System.currentTimeMillis() < deadline) {
			try {
				verify(mailAdapter, atLeastOnce()).send(toCaptor.capture(), anyString(), anyString(),
						textCaptor.capture());
				for (int i = 0; i < toCaptor.getAllValues().size(); i++) {
					if (expectedEmail.equals(toCaptor.getAllValues().get(i))) {
						Matcher matcher = TOKEN_IN_TEXT.matcher(textCaptor.getAllValues().get(i));
						if (matcher.find()) {
							return matcher.group(1);
						}
					}
				}
			}
			catch (AssertionError ignored) {
				// Outbox event listener / worker may still be flushing asynchronously.
			}
			Thread.sleep(100);
		}
		throw new AssertionError("Timed out waiting for password reset email via outbox for " + expectedEmail);
	}

	private String extractAccessToken(MvcResult result) throws Exception {
		JsonNode tree = jsonMapper.readTree(result.getResponse().getContentAsString());
		return tree.get("accessToken").asString();
	}

	private static String extractRefreshTokenCookie(MvcResult result) {
		Cookie cookie = result.getResponse().getCookie("refreshToken");
		if (cookie != null && !cookie.getValue().isBlank()) {
			return cookie.getValue();
		}
		for (String header : result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)) {
			if (header.startsWith("refreshToken=")) {
				int end = header.indexOf(';');
				return end > 0 ? header.substring("refreshToken=".length(), end)
						: header.substring("refreshToken=".length());
			}
		}
		return null;
	}

}
