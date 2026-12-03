package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import javax.crypto.SecretKey;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import org.junit.jupiter.api.Test;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

class JwtTokenProviderTest {

	private static final String TEST_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

	private static final Instant FIXED_NOW = Instant.parse("2026-12-03T08:00:00Z");

	private static SecurityProperties properties() {
		return new SecurityProperties(
				new SecurityProperties.Jwt(TEST_SECRET, Duration.ofMinutes(15), Duration.ofDays(7)),
				new SecurityProperties.Cookie(false), new SecurityProperties.Cors(List.of("http://localhost:5173")));
	}

	private static JwtTokenProvider providerAt(Instant now) {
		Clock clock = Clock.fixed(now, ZoneOffset.UTC);
		JwtConfig config = new JwtConfig();
		SecretKey key = config.jwtSigningKey(properties());
		return new JwtTokenProvider(config.jwtEncoder(key), config.jwtDecoder(key, clock), properties(), clock);
	}

	private static JwtDecoder decoderAt(Instant now) {
		Clock clock = Clock.fixed(now, ZoneOffset.UTC);
		JwtConfig config = new JwtConfig();
		return config.jwtDecoder(config.jwtSigningKey(properties()), clock);
	}

	@Test
	void issuesAccessTokenWithRequiredClaimsAnd15MinuteTtl() {
		UUID userId = UUID.randomUUID();
		JwtTokenProvider provider = providerAt(FIXED_NOW);

		JwtTokenProvider.IssuedAccessToken issued = provider.issueAccessToken(userId, Role.VERIFIED_DOCTOR, "ACTIVE");
		Jwt decoded = decoderAt(FIXED_NOW).decode(issued.token());

		assertThat(issued.issuedAt()).isEqualTo(FIXED_NOW);
		assertThat(issued.expiresAt()).isEqualTo(FIXED_NOW.plus(Duration.ofMinutes(15)));
		assertThat(decoded.getId()).isEqualTo(issued.jti());
		assertThat(decoded.getSubject()).isEqualTo(userId.toString());
		assertThat(decoded.getClaimAsString(JwtTokenProvider.CLAIM_USER_ID)).isEqualTo(userId.toString());
		assertThat(decoded.getClaimAsString(JwtTokenProvider.CLAIM_ROLE)).isEqualTo("VERIFIED_DOCTOR");
		assertThat(decoded.getClaimAsString(JwtTokenProvider.CLAIM_STATUS)).isEqualTo("ACTIVE");
		assertThat(decoded.getClaimAsString(JwtTokenProvider.CLAIM_TOKEN_TYPE)).isEqualTo("ACCESS");
	}

	@Test
	void issuesAndParsesRefreshTokenWith7DayTtl() {
		UUID userId = UUID.randomUUID();
		UUID familyId = UUID.randomUUID();
		JwtTokenProvider provider = providerAt(FIXED_NOW);

		JwtTokenProvider.IssuedRefreshToken issued = provider.issueRefreshToken(userId, familyId);
		JwtTokenProvider.RefreshTokenClaims parsed = provider.parseRefreshToken(issued.token());

		assertThat(issued.expiresAt()).isEqualTo(FIXED_NOW.plus(Duration.ofDays(7)));
		assertThat(parsed.userId()).isEqualTo(userId);
		assertThat(parsed.familyId()).isEqualTo(familyId);
		assertThat(parsed.jti()).isEqualTo(issued.jti());
		assertThat(parsed.issuedAt()).isEqualTo(FIXED_NOW);
		assertThat(parsed.expiresAt()).isEqualTo(FIXED_NOW.plus(Duration.ofDays(7)));
	}

	@Test
	void rejectsExpiredRefreshTokenWithTokenExpired() {
		UUID userId = UUID.randomUUID();
		UUID familyId = UUID.randomUUID();
		String refreshToken = providerAt(FIXED_NOW).issueRefreshToken(userId, familyId).token();

		JwtTokenProvider laterProvider = providerAt(FIXED_NOW.plus(Duration.ofDays(7)).plusSeconds(1));

		assertThatThrownBy(() -> laterProvider.parseRefreshToken(refreshToken)).isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.TOKEN_EXPIRED);
	}

	@Test
	void rejectsAccessTokenPassedAsRefreshToken() {
		String accessToken = providerAt(FIXED_NOW).issueAccessToken(UUID.randomUUID(), Role.NORMAL_USER, "ACTIVE")
			.token();

		assertThatThrownBy(() -> providerAt(FIXED_NOW).parseRefreshToken(accessToken)).isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.TOKEN_INVALID);
	}

	@Test
	void rejectsMalformedOrTamperedRefreshToken() {
		String refreshToken = providerAt(FIXED_NOW).issueRefreshToken(UUID.randomUUID(), UUID.randomUUID()).token();
		String tampered = refreshToken.substring(0, refreshToken.length() - 4) + "AAAA";

		assertThatThrownBy(() -> providerAt(FIXED_NOW).parseRefreshToken(tampered)).isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.TOKEN_INVALID);

		assertThatThrownBy(() -> providerAt(FIXED_NOW).parseRefreshToken("not-a-jwt")).isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.TOKEN_INVALID);

		assertThatThrownBy(() -> providerAt(FIXED_NOW).parseRefreshToken("  ")).isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.UNAUTHENTICATED);
	}

}
