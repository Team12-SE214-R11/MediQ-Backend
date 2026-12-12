package com.mediq.auth.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.RefreshTokenRepository;
import com.mediq.auth.entity.RefreshToken;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.JwtTokenProvider.IssuedAccessToken;
import com.mediq.security.JwtTokenProvider.IssuedRefreshToken;
import com.mediq.security.JwtTokenProvider.RefreshTokenClaims;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService.AccountCredentialView;
import com.mediq.user.UserAccountService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates atomic Refresh Token issuance, rotation with reuse detection, and revocation (NFR-04.5, SD-AUTH-05).
 */
@Service
class RefreshSessionService {

	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshFamilyRevoker refreshFamilyRevoker;
	private final UserAccountService userAccountService;
	private final JwtTokenProvider jwtTokenProvider;
	private final Clock clock;

	RefreshSessionService(RefreshTokenRepository refreshTokenRepository, RefreshFamilyRevoker refreshFamilyRevoker,
			UserAccountService userAccountService, JwtTokenProvider jwtTokenProvider, Clock clock) {
		this.refreshTokenRepository = refreshTokenRepository;
		this.refreshFamilyRevoker = refreshFamilyRevoker;
		this.userAccountService = userAccountService;
		this.jwtTokenProvider = jwtTokenProvider;
		this.clock = clock;
	}

	/** Resets consecutive login failures and starts a new session family with Access and Refresh Tokens. */
	@Transactional
	SessionTokenPair issueNewSession(AccountCredentialView account, ClientMetadata metadata) {
		userAccountService.clearLoginFailures(account.id());
		UUID familyId = UUID.randomUUID();
		return issueTokenPair(account.id(), account.role(), account.status().name(), familyId, metadata);
	}

	/** Validates a Refresh Token cookie, revokes it, and issues a replacement in the same {@code familyId}. */
	@Transactional
	SessionTokenPair rotateSession(String rawRefreshToken, ClientMetadata metadata) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			throw new AppException(CommonErrorCode.UNAUTHENTICATED);
		}
		RefreshTokenClaims claims = jwtTokenProvider.parseRefreshToken(rawRefreshToken);
		Instant now = clock.instant();

		RefreshToken stored = refreshTokenRepository.findByTokenHash(TokenHashUtils.sha256Hex(rawRefreshToken))
			.orElseThrow(() -> new AppException(CommonErrorCode.TOKEN_INVALID));
		if (!stored.getExpiresAt().isAfter(now)) {
			throw new AppException(CommonErrorCode.TOKEN_EXPIRED);
		}
		if (stored.isRevoked()) {
			// Reuse detection (UC-AUTH-005 E5): revoke the entire token family immediately outside the rolling-back tx.
			refreshFamilyRevoker.revokeFamily(stored.getFamilyId(), now);
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}

		AccountCredentialView account = userAccountService.findCredentialsById(stored.getAccountId()).orElse(null);
		if (isAccountIneligible(account, claims.issuedAt())) {
			refreshFamilyRevoker.revokeFamily(stored.getFamilyId(), now);
			// A suspended account tells the client why the session ended; anything else stays a plain TOKEN_REVOKED.
			throw account != null && account.status() == AccountStatus.SUSPENDED
					? AppException.tokenRevokedBySuspension(account.suspendedUntil())
					: new AppException(CommonErrorCode.TOKEN_REVOKED);
		}

		if (refreshTokenRepository.markRevokedIfActive(stored.getId(), now) != 1) {
			refreshFamilyRevoker.revokeFamily(stored.getFamilyId(), now);
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}

		return issueTokenPair(account.id(), account.role(), account.status().name(), stored.getFamilyId(), metadata);
	}

	/** Revokes only the single Refresh Token belonging to the caller's active session. */
	@Transactional
	void logoutSession(UUID accountId, String rawRefreshToken) {
		RefreshToken stored = verifyOwnedRefreshToken(accountId, rawRefreshToken);
		Instant now = clock.instant();
		if (refreshTokenRepository.markRevokedIfActive(stored.getId(), now) != 1) {
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}
	}

	/** Confirms the Refresh Token cookie is active and owned by {@code accountId}, returning its {@code familyId}. */
	@Transactional(readOnly = true)
	UUID requireActiveSessionFamily(UUID accountId, String rawRefreshToken) {
		RefreshToken stored = verifyOwnedRefreshToken(accountId, rawRefreshToken);
		if (stored.isRevoked()) {
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}
		return stored.getFamilyId();
	}

	/** Revokes every active Refresh Token owned by {@code accountId} across all sessions. */
	@Transactional
	void revokeAllForAccount(UUID accountId, Instant now) {
		refreshTokenRepository.revokeAllActiveByAccountId(accountId, now);
	}

	/** Revokes active Refresh Tokens in every session family except {@code currentFamilyId}. */
	@Transactional
	void revokeOtherFamilies(UUID accountId, UUID currentFamilyId, Instant now) {
		refreshTokenRepository.revokeOtherFamiliesByAccountId(accountId, currentFamilyId, now);
	}

	/** Verifies JWT signature, expiry, account ownership, and DB existence for a Refresh Token cookie. */
	private RefreshToken verifyOwnedRefreshToken(UUID accountId, String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			throw new AppException(CommonErrorCode.UNAUTHENTICATED);
		}
		RefreshTokenClaims claims = jwtTokenProvider.parseRefreshToken(rawRefreshToken);
		if (!claims.userId().equals(accountId)) {
			throw new AppException(CommonErrorCode.TOKEN_INVALID);
		}

		RefreshToken stored = refreshTokenRepository.findByTokenHash(TokenHashUtils.sha256Hex(rawRefreshToken))
			.orElseThrow(() -> new AppException(CommonErrorCode.TOKEN_INVALID));
		if (!stored.getAccountId().equals(accountId)) {
			throw new AppException(CommonErrorCode.TOKEN_INVALID);
		}
		if (!stored.getExpiresAt().isAfter(clock.instant())) {
			throw new AppException(CommonErrorCode.TOKEN_EXPIRED);
		}
		return stored;
	}

	/** Mints and persists a paired Access Token and hashed Refresh Token under {@code familyId}. */
	private SessionTokenPair issueTokenPair(UUID accountId, Role role, String status, UUID familyId,
			ClientMetadata metadata) {
		IssuedAccessToken accessToken = jwtTokenProvider.issueAccessToken(accountId, role, status);
		IssuedRefreshToken refreshToken = jwtTokenProvider.issueRefreshToken(accountId, familyId);
		ClientMetadata safeMetadata = metadata != null ? metadata : ClientMetadata.empty();

		refreshTokenRepository.save(RefreshToken.issue(accountId, familyId, TokenHashUtils.sha256Hex(refreshToken.token()),
				refreshToken.issuedAt(), refreshToken.expiresAt(), safeMetadata.ipAddress(),
				safeMetadata.userAgent()));

		return new SessionTokenPair(AuthMapper.toSessionResponse(accessToken), refreshToken.token());
	}

	/** Checks whether the account is deleted, suspended, unverified, or invalidated by cutoff timestamp. */
	private static boolean isAccountIneligible(AccountCredentialView account, Instant refreshIssuedAt) {
		if (account == null || account.status() != AccountStatus.ACTIVE || !account.emailVerified()) {
			return true;
		}
		return account.tokenValidAfter() != null && !refreshIssuedAt.isAfter(account.tokenValidAfter());
	}

}
