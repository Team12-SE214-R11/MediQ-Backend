package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mediq.auth.internal.TokenHashUtils;
import com.mediq.common.mail.MailAdapter;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * End-to-end integration test against real PostgreSQL and Redis verifying register -> outbox email ->
 * resend rate limit -> verify email lifecycle.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthRegistrationVerificationIntegrationTest {

	private static final Pattern TOKEN_IN_TEXT = Pattern.compile("token=([^&\\s]+)");

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@MockitoBean
	private MailAdapter mailAdapter;

	private final String suffix = UUID.randomUUID().toString().substring(0, 8);
	private final String email = "auth.it." + suffix + "@example.test";
	private final String unknownEmail = "missing." + email;
	private UUID createdAccountId;

	@AfterEach
	void cleanUp() {
		redisTemplate.delete(resendKey(email));
		redisTemplate.delete(resendKey(unknownEmail));
		if (createdAccountId != null) {
			jdbcTemplate.update("DELETE FROM email_outbox WHERE account_id = ?", createdAccountId);
			jdbcTemplate.update("DELETE FROM email_verification_tokens WHERE account_id = ?", createdAccountId);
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
	void registerResendAndVerifyEmailWorkEndToEndWithPostgresAndRedis() throws Exception {
		String username = "auth_it_" + suffix;

		String responseJson = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{
					  "email": "%s",
					  "username": "%s",
					  "displayName": "Người Dùng Kiểm Thử",
					  "password": "MediQ2026!"
					}
					""".formatted(email, username)))
			.andExpect(status().isCreated())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.role").value("NORMAL_USER"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.emailVerified").value(false))
			.andReturn()
			.getResponse()
			.getContentAsString();

		Account account = accountRepository.findByEmailAndDeletedAtIsNull(email).orElseThrow();
		createdAccountId = account.getId();
		assertThat(responseJson).contains(createdAccountId.toString());

		ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
		verify(mailAdapter, timeout(5_000).atLeastOnce()).send(anyString(), anyString(), anyString(),
				textCaptor.capture());
		String firstToken = extractToken(textCaptor.getValue());

		// TC-AUTH-38: both addresses yield the same 200, 429, 429, 429 sequence.
		String accepted = assertResendSequence(email);
		assertThat(assertResendSequence(unknownEmail)).isEqualTo(accepted);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM email_outbox WHERE to_email = ?",
				Integer.class, unknownEmail)).isZero();

		verify(mailAdapter, timeout(5_000).times(2)).send(anyString(), anyString(), anyString(),
				textCaptor.capture());
		String secondToken = extractToken(textCaptor.getValue());
		assertThat(secondToken).isNotEqualTo(firstToken);

		// Old token invalidated -> 400 VERIFICATION_TOKEN_INVALID
		mvc.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "%s" }
				""".formatted(firstToken)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VERIFICATION_TOKEN_INVALID"));

		// Latest token succeeds -> email_verified becomes true
		mvc.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "%s" }
				""".formatted(secondToken)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.message").value("Email đã được xác minh. Bạn có thể đăng nhập."));

		Account verified = accountRepository.findById(createdAccountId).orElseThrow();
		assertThat(verified.isEmailVerified()).isTrue();

		// Verification must not reset the cooldown. After expiry, return the same 200 without sending.
		resend(email).andExpect(status().isTooManyRequests());
		redisTemplate.delete(resendKey(email));
		assertThat(assertResendSequence(email)).isEqualTo(accepted);
		verify(mailAdapter, times(2)).send(anyString(), anyString(), anyString(), anyString());
	}

	private String assertResendSequence(String address) throws Exception {
		String accepted = resend(address).andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.message").isNotEmpty())
			.andReturn().getResponse().getContentAsString();

		String variant = "  " + address.toUpperCase(Locale.ROOT) + "  ";
		for (String repeat : new String[] { variant, address, address }) {
			var result = resend(repeat).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
				.andExpect(header().exists(HttpHeaders.RETRY_AFTER));
			int retry = Integer.parseInt(result.andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER));
			assertThat(retry).isBetween(1, 60);
			result.andExpect(jsonPath("$.details.retryAfterSeconds").value(retry));
		}
		return accepted;
	}

	private ResultActions resend(String address) throws Exception {
		return mvc.perform(post("/api/v1/auth/resend-verification").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "email": "%s" }
					""".formatted(address)));
	}

	private static String resendKey(String address) {
		return "mediq:rate:resend:" + TokenHashUtils.sha256Hex(address);
	}

	private static String extractToken(String textBody) {
		Matcher matcher = TOKEN_IN_TEXT.matcher(textBody);
		assertThat(matcher.find()).isTrue();
		return matcher.group(1);
	}

}
