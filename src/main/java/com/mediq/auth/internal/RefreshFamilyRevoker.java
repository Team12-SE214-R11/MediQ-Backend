package com.mediq.auth.internal;

import java.time.Instant;
import java.util.UUID;

import com.mediq.auth.RefreshTokenRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Revokes a compromised Refresh Token family in an independent transaction so the revocation persists even when the
 * caller throws {@code TOKEN_REVOKED} and rolls back its outer transaction (NFR-04.5, SD-AUTH-05).
 */
@Component
class RefreshFamilyRevoker {

	private final RefreshTokenRepository refreshTokenRepository;

	RefreshFamilyRevoker(RefreshTokenRepository refreshTokenRepository) {
		this.refreshTokenRepository = refreshTokenRepository;
	}

	/** Revokes all non-revoked tokens sharing {@code familyId} inside a committed {@code REQUIRES_NEW} transaction. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	void revokeFamily(UUID familyId, Instant revokedAt) {
		refreshTokenRepository.revokeAllActiveByFamilyId(familyId, revokedAt);
	}

}
