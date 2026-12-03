package com.mediq.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.stereotype.Component;

/**
 * Issues and verifies MediQ JWT Access Tokens (15 minutes) and Refresh Tokens (7 days) using Nimbus JOSE+JWT.
 */
@Component
public class JwtTokenProvider {

	public static final String CLAIM_USER_ID = "userId";

	public static final String CLAIM_ROLE = "role";

	public static final String CLAIM_STATUS = "status";

	public static final String CLAIM_TOKEN_TYPE = "tokenType";

	public static final String CLAIM_FAMILY_ID = "familyId";

	public static final String TOKEN_TYPE_ACCESS = "ACCESS";

	public static final String TOKEN_TYPE_REFRESH = "REFRESH";

	private static final JwsHeader HS256_HEADER = JwsHeader.with(MacAlgorithm.HS256).build();

	private final JwtEncoder jwtEncoder;

	private final JwtDecoder jwtDecoder;

	private final SecurityProperties properties;

	private final Clock clock;

	public JwtTokenProvider(JwtEncoder jwtEncoder, JwtDecoder jwtDecoder, SecurityProperties properties, Clock clock) {
		this.jwtEncoder = jwtEncoder;
		this.jwtDecoder = jwtDecoder;
		this.properties = properties;
		this.clock = clock;
	}

	public IssuedAccessToken issueAccessToken(UUID userId, Role role, String status) {
		Instant issuedAt = clock.instant();
		Instant expiresAt = issuedAt.plus(properties.jwt().accessTtl());
		String jti = UUID.randomUUID().toString();

		JwtClaimsSet claims = JwtClaimsSet.builder()
			.id(jti)
			.subject(userId.toString())
			.issuedAt(issuedAt)
			.expiresAt(expiresAt)
			.claim(CLAIM_USER_ID, userId.toString())
			.claim(CLAIM_ROLE, role.name())
			.claim(CLAIM_STATUS, status)
			.claim(CLAIM_TOKEN_TYPE, TOKEN_TYPE_ACCESS)
			.build();

		String token = jwtEncoder.encode(JwtEncoderParameters.from(HS256_HEADER, claims)).getTokenValue();
		return new IssuedAccessToken(token, jti, userId, role, status, issuedAt, expiresAt);
	}

	public IssuedRefreshToken issueRefreshToken(UUID userId, UUID familyId) {
		Instant issuedAt = clock.instant();
		Instant expiresAt = issuedAt.plus(properties.jwt().refreshTtl());
		String jti = UUID.randomUUID().toString();

		JwtClaimsSet claims = JwtClaimsSet.builder()
			.id(jti)
			.subject(userId.toString())
			.issuedAt(issuedAt)
			.expiresAt(expiresAt)
			.claim(CLAIM_FAMILY_ID, familyId.toString())
			.claim(CLAIM_TOKEN_TYPE, TOKEN_TYPE_REFRESH)
			.build();

		String token = jwtEncoder.encode(JwtEncoderParameters.from(HS256_HEADER, claims)).getTokenValue();
		return new IssuedRefreshToken(token, jti, userId, familyId, issuedAt, expiresAt);
	}

	/**
	 * Verifies format, signature, expiry and tokenType of a Refresh Token before any database lookup (SD-AUTH-05).
	 */
	public RefreshTokenClaims parseRefreshToken(String rawToken) {
		if (rawToken == null || rawToken.isBlank()) {
			throw new AppException(CommonErrorCode.UNAUTHENTICATED);
		}
		Jwt jwt = decodeJwt(rawToken);
		if (!TOKEN_TYPE_REFRESH.equals(jwt.getClaimAsString(CLAIM_TOKEN_TYPE))) {
			throw new AppException(CommonErrorCode.TOKEN_INVALID);
		}
		try {
			UUID userId = UUID.fromString(jwt.getSubject());
			UUID familyId = UUID.fromString(jwt.getClaimAsString(CLAIM_FAMILY_ID));
			String jti = jwt.getId();
			if (jti == null || jti.isBlank()) {
				throw new AppException(CommonErrorCode.TOKEN_INVALID);
			}
			return new RefreshTokenClaims(userId, familyId, jti, jwt.getIssuedAt(), jwt.getExpiresAt());
		}
		catch (IllegalArgumentException | NullPointerException ex) {
			throw new AppException(CommonErrorCode.TOKEN_INVALID);
		}
	}

	private Jwt decodeJwt(String rawToken) {
		try {
			return jwtDecoder.decode(rawToken);
		}
		catch (JwtValidationException ex) {
			String message = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(Locale.ROOT);
			if (message.contains("expired")) {
				throw new AppException(CommonErrorCode.TOKEN_EXPIRED);
			}
			throw new AppException(CommonErrorCode.TOKEN_INVALID);
		}
		catch (JwtException ex) {
			throw new AppException(CommonErrorCode.TOKEN_INVALID);
		}
	}

	public record IssuedAccessToken(String token, String jti, UUID userId, Role role, String status, Instant issuedAt,
			Instant expiresAt) {
	}

	public record IssuedRefreshToken(String token, String jti, UUID userId, UUID familyId, Instant issuedAt,
			Instant expiresAt) {
	}

	public record RefreshTokenClaims(UUID userId, UUID familyId, String jti, Instant issuedAt, Instant expiresAt) {
	}

}
