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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Integration test against real PostgreSQL and Redis from {@code docker compose up -d --wait}: verifies that a
 * blacklisted Access Token is immediately rejected with {@code 401 TOKEN_REVOKED} and carries a bounded TTL in Redis.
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
	private StringRedisTemplate redisTemplate;

	private final List<String> createdKeys = new ArrayList<>();

	@AfterEach
	void cleanupRedisKeys() {
		if (!createdKeys.isEmpty()) {
			redisTemplate.delete(createdKeys);
			createdKeys.clear();
		}
	}

	@Test
	void blacklistedAccessTokenIsRejectedImmediatelyWithTokenRevokedAndHasPositiveTtl() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		String redisKey = "mediq:blacklist:jti:" + issued.jti();
		createdKeys.add(redisKey);

		// Before revocation: Bearer token passes security filters (unknown probe path yields 404 from MVC).
		mvc.perform(get("/api/v1/integration-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isNotFound());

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
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.VERIFIED_DOCTOR,
				"ACTIVE");
		String redisKey = "mediq:revoked_account:" + userId;
		createdKeys.add(redisKey);

		tokenRevocationStore.revokeAccountTokens(userId, Instant.now());

		mvc.perform(get("/api/v1/integration-probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

}
