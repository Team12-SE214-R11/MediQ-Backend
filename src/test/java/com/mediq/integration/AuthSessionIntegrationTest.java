package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import com.mediq.auth.AuthErrorCode;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Integration test against real PostgreSQL and Redis verifying login lockout, Refresh Token rotation with family
 * reuse detection, and logout cookie/session revocation.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthSessionIntegrationTest {

	private static final String ORIGIN = "http://localhost:5173";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private JsonMapper jsonMapper;

	private UUID createdAccountId;

	@AfterEach
	void cleanUp() {
		if (createdAccountId != null) {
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
	void loginRefreshRotationReuseDetectionAndLogoutWorkEndToEnd() throws Exception {
		Account account = createVerifiedUser();

		// Session 1 login
		MvcResult login1 = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail())))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.tokenType").value("Bearer"))
			.andExpect(jsonPath("$.role").value("NORMAL_USER"))
			.andReturn();

		String rt1 = extractRefreshTokenCookie(login1);
		assertThat(rt1).isNotBlank();

		// Independent Session 2 login must not be affected when Session 1 rotates or suffers reuse.
		MvcResult login2 = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail())))
			.andExpect(status().isOk())
			.andReturn();
		String accessToken2 = extractAccessToken(login2);
		String rt2 = extractRefreshTokenCookie(login2);

		// Rotate Session 1: rt1 -> rt1b
		MvcResult rotated1 = mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
			.cookie(new Cookie("refreshToken", rt1)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accessToken").isNotEmpty())
			.andReturn();
		String rt1b = extractRefreshTokenCookie(rotated1);
		assertThat(rt1b).isNotBlank().isNotEqualTo(rt1);

		// Replay old rt1 -> reuse detection revokes Session 1's entire family (including rt1b)
		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
			.cookie(new Cookie("refreshToken", rt1)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
			.cookie(new Cookie("refreshToken", rt1b)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));

		// Session 2 must still work and logout cleanly
		mvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.ORIGIN, ORIGIN)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken2)
			.cookie(new Cookie("refreshToken", rt2)))
			.andExpect(status().isNoContent())
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
			.cookie(new Cookie("refreshToken", rt2)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

	@Test
	void wrongPasswordAndUnknownOrDeletedEmailReturnTheSameLoginError() throws Exception {
		Account account = createVerifiedUser();
		String email = account.getEmail();

		assertInvalidCredentials(email);
		assertInvalidCredentials("missing." + email);
		assertThat(accountRepository.findById(account.getId()).orElseThrow().getFailedLoginCount()).isOne();

		// BR-25 scrubs the email and resets the failure count on deletion.
		jdbcTemplate.update("UPDATE accounts SET status = 'DELETED' WHERE id = ?", account.getId());
		assertInvalidCredentials(email);
		assertThat(accountRepository.findById(account.getId()).orElseThrow().getFailedLoginCount()).isZero();
	}

	@Test
	void fiveConsecutiveWrongPasswordsLockLoginEvenForCorrectPassword() throws Exception {
		Account account = createVerifiedUser();

		for (int i = 0; i < 5; i++) {
			assertInvalidCredentials(account.getEmail());
		}

		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail())))
			.andExpect(status().isLocked())
			.andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"))
			.andExpect(jsonPath("$.details.lockExpiresAt").isNotEmpty());
	}

	private void assertInvalidCredentials(String email) throws Exception {
		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "WrongPassword1!" }
				""".formatted(email)))
			.andExpect(status().isUnauthorized())
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.status").value(401))
			.andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
			.andExpect(jsonPath("$.message").value(AuthErrorCode.INVALID_CREDENTIALS.defaultMessage()))
			.andExpect(jsonPath("$.errors").value(nullValue()))
			.andExpect(jsonPath("$.details").value(nullValue()));
	}

	private Account createVerifiedUser() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("session.it." + suffix + "@example.test", "session_it_" + suffix,
				"Session Tester", passwordEncoder.encode("MediQ2026!"), Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		createdAccountId = saved.getId();
		return saved;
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
