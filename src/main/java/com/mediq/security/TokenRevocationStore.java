package com.mediq.security;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory revocation store backed by Redis for instant Access Token invalidation on logout, suspension, or deletion
 * (ADR-001 #11, NFR-04.6).
 */
public interface TokenRevocationStore {

	void blacklistAccessToken(String jti, Instant expiresAt);

	boolean isAccessTokenBlacklisted(String jti);

	void revokeAccountTokens(UUID accountId, Instant revokedAt);

	Optional<Instant> findAccountRevokedAt(UUID accountId);

}
