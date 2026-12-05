package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mediq.common.mail.MailAdapter;
import com.mediq.user.entity.Account;
import com.mediq.user.AccountRepository;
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

	private UUID createdAccountId;

	@AfterEach
	void cleanUp() {
		if (createdAccountId != null) {
			redisTemplate.delete("mediq:rate:resend:" + createdAccountId);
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
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		String email = "auth.it." + suffix + "@example.test";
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

		// Resend issues a new token and invalidates the first one; second immediate resend hits 429 cooldown.
		mvc.perform(post("/api/v1/auth/resend-verification").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "email": "%s" }
					""".formatted(email)))
			.andExpect(status().isOk());

		verify(mailAdapter, timeout(5_000).times(2)).send(anyString(), anyString(), anyString(),
				textCaptor.capture());
		String secondToken = extractToken(textCaptor.getValue());
		assertThat(secondToken).isNotEqualTo(firstToken);

		mvc.perform(post("/api/v1/auth/resend-verification").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "email": "%s" }
					""".formatted(email)))
			.andExpect(status().isTooManyRequests())
			.andExpect(header().exists(HttpHeaders.RETRY_AFTER))
			.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));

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

		// Already-verified account gets the same generic 200 as unknown emails and no new email (anti-enumeration).
		mvc.perform(post("/api/v1/auth/resend-verification").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "email": "%s" }
					""".formatted(email)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.code").doesNotExist());
		verify(mailAdapter, times(2)).send(anyString(), anyString(), anyString(), anyString());
	}

	private static String extractToken(String textBody) {
		Matcher matcher = TOKEN_IN_TEXT.matcher(textBody);
		assertThat(matcher.find()).isTrue();
		return matcher.group(1);
	}

}
