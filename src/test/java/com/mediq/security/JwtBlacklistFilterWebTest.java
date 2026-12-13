package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.ErrorResponseWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Verifies JwtBlacklistFilter against mocked Redis store and DB fallback lookup. */
@WebMvcTest(controllers = JwtBlacklistFilterWebTest.ProtectedController.class)
@Import({ SecurityConfig.class, JwtTokenProvider.class, JwtBlacklistFilterWebTest.ProtectedController.class })
class JwtBlacklistFilterWebTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private JwtEncoder jwtEncoder;

	@Autowired
	private SecurityProperties securityProperties;

	@Autowired
	private Clock clock;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@BeforeEach
	void stubDefaultActiveAccount() {
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	@Test
	void allowsValidActiveAccessTokenNotInBlacklist() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isOk());

		verify(tokenRevocationStore).cacheAuthStateIfAbsent(userId,
				new AccountRevocationLookup.AccountAuthState(true, null), java.time.Duration.ofSeconds(30));
	}

	@Test
	void allowsCachedActiveAccountWithoutQueryingDb() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(tokenRevocationStore.findCachedAuthState(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isOk());

		verifyNoInteractions(accountRevocationLookup);
	}

	@Test
	void rejectsBlacklistedJtiWith401TokenRevoked() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(tokenRevocationStore.isAccessTokenBlacklisted(issued.jti())).thenReturn(true);

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.status").value(401))
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

	@Test
	void rejectsTokenIssuedBeforeOrAtAccountRevocationCutoffInRedis() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(tokenRevocationStore.findCachedAuthState(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, issued.issuedAt().plusSeconds(5))));

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"))
			.andExpect(jsonPath("$.details").value(nullValue()));

		verifyNoInteractions(accountRevocationLookup);
	}

	@Test
	void rejectsTokenWhenDbFallbackShowsAccountSuspendedOrRevoked() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(accountRevocationLookup.findAuthState(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(false, issued.issuedAt())));

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

	@Test
	void aSuspendedAccountEndsTheSessionWithTheSuspensionReasonAndEnd() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(accountRevocationLookup.findAuthState(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(false, issued.issuedAt())));
		when(accountRevocationLookup.findSuspension(userId)).thenReturn(Optional
			.of(new AccountRevocationLookup.Suspension(Instant.parse("2027-01-01T00:00:00Z"))));

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"))
			.andExpect(jsonPath("$.details.reason").value("ACCOUNT_SUSPENDED"))
			.andExpect(jsonPath("$.details.suspendedUntil").value("2027-01-01T00:00:00Z"));
	}

	@Test
	void anIndefiniteSuspensionHasANullEnd() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(tokenRevocationStore.findCachedAuthState(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(false, issued.issuedAt())));
		when(accountRevocationLookup.findSuspension(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.Suspension(null)));

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.details.reason").value("ACCOUNT_SUSPENDED"))
			.andExpect(jsonPath("$.details.suspendedUntil").value(nullValue()));
	}

	@Test
	void anAccountThatIsInactiveForAnotherReasonGivesNoReason() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(accountRevocationLookup.findAuthState(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(false, issued.issuedAt())));
		when(accountRevocationLookup.findSuspension(userId)).thenReturn(Optional.empty());

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"))
			.andExpect(jsonPath("$.details").value(nullValue()));
	}

	@Test
	void allowsTokenIssuedStrictlyAfterRevocationCutoff() throws Exception {
		UUID userId = UUID.randomUUID();
		Instant now = clock.instant();
		JwtTokenProvider tokenIssuer = new JwtTokenProvider(jwtEncoder,
				new JwtConfig().jwtDecoder(new JwtConfig().jwtSigningKey(securityProperties), clock),
				securityProperties, Clock.fixed(now, ZoneOffset.UTC));
		JwtTokenProvider.IssuedAccessToken issued = tokenIssuer.issueAccessToken(userId, Role.NORMAL_USER, "ACTIVE");
		when(tokenRevocationStore.findCachedAuthState(userId))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, now.minusSeconds(2))));

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isOk());
	}

	@Test
	void rejectsRefreshTokenPresentedAsBearerTokenWithTokenInvalid() throws Exception {
		String refreshToken = jwtTokenProvider.issueRefreshToken(UUID.randomUUID(), UUID.randomUUID()).token();

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
	}

	@Test
	void returnsJsonErrorEnvelopeWhenRedisThrowsDataAccessException() throws Exception {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(userId, Role.NORMAL_USER,
				"ACTIVE");
		when(tokenRevocationStore.isAccessTokenBlacklisted(issued.jti()))
			.thenThrow(new RedisConnectionFailureException("Redis unreachable"));

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.status").value(500))
			.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
	}

	@Test
	void rejectsTokenWhenAccountIsMissingInDbWith401TokenRevoked() throws Exception {
		UUID missingUserId = UUID.randomUUID();
		JwtTokenProvider.IssuedAccessToken issued = jwtTokenProvider.issueAccessToken(missingUserId, Role.NORMAL_USER,
				"ACTIVE");
		when(accountRevocationLookup.findAuthState(missingUserId)).thenReturn(Optional.empty());

		mvc.perform(get("/api/v1/probe/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issued.token()))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_REVOKED"));
	}

	@Test
	void constructorRequiresNonNullAccountRevocationLookup() {
		assertThatThrownBy(() -> new JwtBlacklistFilter(tokenRevocationStore, null, mock(ErrorResponseWriter.class)))
			.isInstanceOf(NullPointerException.class)
			.hasMessageContaining("accountRevocationLookup");
	}

	@RestController
	static class ProtectedController {

		@GetMapping("/probe/me")
		String me() {
			return "ok";
		}

	}

}
