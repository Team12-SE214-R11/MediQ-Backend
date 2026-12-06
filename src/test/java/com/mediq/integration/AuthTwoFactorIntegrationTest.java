package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Integration test against real PostgreSQL and Redis verifying TOTP 2FA setup/enable/disable, encrypted storage,
 * login challenge issuance, 5-attempt challenge cancellation + global lockout, and Admin disable prohibition.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthTwoFactorIntegrationTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private ApplicationContext applicationContext;

	@Value("${mediq.security.admin.totp-secret:}")
	private String configuredAdminTotpSecret;

	@Autowired
	private JsonMapper jsonMapper;

	private UUID createdAccountId;

	@AfterEach
	void cleanUp() {
		if (createdAccountId != null) {
			redisTemplate.delete("mediq:2fa:setup:" + createdAccountId);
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
	void setupEnableVerifyChallengeAndDisableTwoFactorWorkEndToEnd() throws Exception {
		Account account = createVerifiedUser();

		// 1. Password-only login works before 2FA is enabled.
		MvcResult initialLogin = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail()))).andExpect(status().isOk()).andReturn();
		String accessToken = jsonMapper.readTree(initialLogin.getResponse().getContentAsString())
			.get("accessToken")
			.asString();

		// 2. SETUP generates Base32 seed and otpauth URI without activating 2FA yet.
		MvcResult setupResult = mvc.perform(put("/api/v1/auth/2fa")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "action": "SETUP" }
					"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.twoFactorEnabled").value(false))
			.andExpect(jsonPath("$.secret").isNotEmpty())
			.andExpect(jsonPath("$.otpauthUri").isNotEmpty())
			.andReturn();
		String secret = jsonMapper.readTree(setupResult.getResponse().getContentAsString()).get("secret").asString();

		// 3. ENABLE verifies password + TOTP code and persists encrypted totp_secret in DB.
		String code = generateTotpCode(secret, Instant.now());
		mvc.perform(put("/api/v1/auth/2fa")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "action": "ENABLE", "currentPassword": "MediQ2026!", "totpCode": "%s" }
					""".formatted(code)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.twoFactorEnabled").value(true));

		Account updated = accountRepository.findById(account.getId()).orElseThrow();
		assertThat(updated.isTwoFactorEnabled()).isTrue();
		assertThat(updated.getTotpSecret()).startsWith("v1:").doesNotContain(secret);

		// 4. Subsequent login returns PendingTwoFactorResponse without Set-Cookie.
		MvcResult challengeLogin = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail())))
			.andExpect(status().isOk())
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.requiresTwoFactor").value(true))
			.andExpect(jsonPath("$.expiresIn").value(300))
			.andReturn();
		String challengeToken = jsonMapper.readTree(challengeLogin.getResponse().getContentAsString())
			.get("challengeToken")
			.asString();

		// 5. Five consecutive wrong TOTP codes cancel the challenge and record a login failure.
		String wrongCode = "000000".equals(code) ? "999999" : "000000";
		for (int i = 1; i <= 4; i++) {
			mvc.perform(post("/api/v1/auth/2fa/verify").contentType(MediaType.APPLICATION_JSON).content("""
					{ "challengeToken": "%s", "totpCode": "%s" }
					""".formatted(challengeToken, wrongCode)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("TOTP_INVALID"));
		}
		mvc.perform(post("/api/v1/auth/2fa/verify").contentType(MediaType.APPLICATION_JSON).content("""
				{ "challengeToken": "%s", "totpCode": "%s" }
				""".formatted(challengeToken, wrongCode)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("CHALLENGE_EXPIRED"));
		assertThat(accountRepository.findById(account.getId()).orElseThrow().getFailedLoginCount()).isEqualTo((short) 1);

		// 6. Fresh challenge + valid TOTP issues Access + Refresh cookie and resets failedLoginCount.
		MvcResult challengeLogin2 = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "%s", "password": "MediQ2026!" }
				""".formatted(account.getEmail()))).andExpect(status().isOk()).andReturn();
		String challengeToken2 = jsonMapper.readTree(challengeLogin2.getResponse().getContentAsString())
			.get("challengeToken")
			.asString();

		String validCode = generateTotpCode(secret, Instant.now());
		MvcResult verifyResult = mvc.perform(post("/api/v1/auth/2fa/verify").contentType(MediaType.APPLICATION_JSON).content("""
				{ "challengeToken": "%s", "totpCode": "%s" }
				""".formatted(challengeToken2, validCode)))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=")))
			.andExpect(jsonPath("$.accessToken").isNotEmpty())
			.andReturn();
		JsonNode verifyJson = jsonMapper.readTree(verifyResult.getResponse().getContentAsString());
		String verifiedAccessToken = verifyJson.get("accessToken").asString();
		assertThat(accountRepository.findById(account.getId()).orElseThrow().getFailedLoginCount()).isZero();

		// 7. DISABLE clears two_factor_enabled and totp_secret.
		mvc.perform(put("/api/v1/auth/2fa")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + verifiedAccessToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "action": "DISABLE", "currentPassword": "MediQ2026!", "totpCode": "%s" }
					""".formatted(generateTotpCode(secret, Instant.now()))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.twoFactorEnabled").value(false));
		Account disabled = accountRepository.findById(account.getId()).orElseThrow();
		assertThat(disabled.isTwoFactorEnabled()).isFalse();
		assertThat(disabled.getTotpSecret()).isNull();
	}

	@Test
	void adminAccountCannotDisableTwoFactor() throws Exception {
		Optional<Account> seededAdmin = accountRepository.findByEmailAndDeletedAtIsNull("admin@mediq.health");
		if (seededAdmin.isEmpty()) {
			return;
		}
		String adminAccess = jwtTokenProvider.issueAccessToken(seededAdmin.get().getId(), Role.ADMIN, "ACTIVE").token();

		mvc.perform(put("/api/v1/auth/2fa")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAccess)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "action": "DISABLE", "currentPassword": "MediQ@1234", "totpCode": "012345" }
					"""))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
	}

	@Test
	void adminAccountSyncedFromEnvRequiresTotpChallengeOnLogin() throws Exception {
		assertThat(configuredAdminTotpSecret).isNotBlank();

		Optional<Account> existingAdmin = accountRepository.findFirstByRoleAndDeletedAtIsNull(Role.ADMIN);
		String adminEmail;
		String adminPassword;
		UUID adminId;
		if (existingAdmin.isPresent()) {
			adminId = existingAdmin.get().getId();
			adminEmail = existingAdmin.get().getEmail();
			adminPassword = "MediQ@1234";
		}
		else {
			adminId = UUID.randomUUID();
			adminEmail = "admin.it." + adminId.toString().substring(0, 8) + "@example.test";
			adminPassword = "AdminPass2026!";
			jdbcTemplate.update("""
					INSERT INTO accounts (id, email, username, display_name, password_hash, role, status, email_verified, created_at)
					VALUES (?, ?, ?, 'Admin Integration', ?, 'ADMIN', 'ACTIVE', true, now())
					""", adminId, adminEmail, "admin_it_" + adminId.toString().substring(0, 8),
					passwordEncoder.encode(adminPassword));
			createdAccountId = adminId;
		}

		ApplicationRunner bootstrap = applicationContext.getBean("adminTwoFactorBootstrap", ApplicationRunner.class);
		bootstrap.run(new DefaultApplicationArguments());

		Account syncedAdmin = accountRepository.findById(adminId).orElseThrow();
		assertThat(syncedAdmin.isTwoFactorEnabled()).isTrue();
		assertThat(syncedAdmin.getTotpSecret()).startsWith("v1:");

		MvcResult loginResult = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "email": "%s", "password": "%s" }
					""".formatted(adminEmail, adminPassword)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.requiresTwoFactor").value(true))
			.andExpect(jsonPath("$.challengeToken").isNotEmpty())
			.andReturn();
		String challengeToken = jsonMapper.readTree(loginResult.getResponse().getContentAsString())
			.get("challengeToken")
			.asText();

		String totpCode = generateTotpCode(configuredAdminTotpSecret, Instant.now());
		mvc.perform(post("/api/v1/auth/2fa/verify").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "challengeToken": "%s", "totpCode": "%s" }
					""".formatted(challengeToken, totpCode)))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=")))
			.andExpect(jsonPath("$.accessToken").isNotEmpty())
			.andExpect(jsonPath("$.role").value("ADMIN"));
	}

	private Account createVerifiedUser() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("totp.it." + suffix + "@example.test", "totp_it_" + suffix,
				"TwoFactor Tester", passwordEncoder.encode("MediQ2026!"), Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		createdAccountId = saved.getId();
		return saved;
	}

	private static String generateTotpCode(String base32Secret, Instant now) throws GeneralSecurityException {
		String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
		byte[] key = new byte[(base32Secret.length() * 5) / 8];
		int buffer = 0;
		int bits = 0;
		int idx = 0;
		for (int i = 0; i < base32Secret.length(); i++) {
			buffer = (buffer << 5) | alphabet.indexOf(base32Secret.charAt(i));
			bits += 5;
			if (bits >= 8) {
				key[idx++] = (byte) ((buffer >> (bits - 8)) & 0xFF);
				bits -= 8;
			}
		}
		long step = Math.floorDiv(now.getEpochSecond(), 30L);
		Mac mac = Mac.getInstance("HmacSHA1");
		mac.init(new SecretKeySpec(key, "HmacSHA1"));
		byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
		int offset = hash[hash.length - 1] & 0x0F;
		int binary = ((hash[offset] & 0x7F) << 24)
				| ((hash[offset + 1] & 0xFF) << 16)
				| ((hash[offset + 2] & 0xFF) << 8)
				| (hash[offset + 3] & 0xFF);
		return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
	}

}
