package com.mediq.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory revocation and {@code token_valid_after} cache backed by Redis for instant Access Token validation
 * on logout, password change, suspension, or deletion (ADR-001 #11, NFR-04.6).
 */
public interface TokenRevocationStore {

	/** Adds a single Access Token {@code jti} to the Redis blacklist until its natural expiration. */
	void blacklistAccessToken(String jti, Instant expiresAt);

	/** Returns whether the given Access Token {@code jti} has been blacklisted via logout. */
	boolean isAccessTokenBlacklisted(String jti);

	/** Caches the authoritative account auth state ({@code active} and {@code token_valid_after}) in Redis. */
	void cacheAuthState(UUID accountId, AccountRevocationLookup.AccountAuthState authState);

	/**
	 * Caches a DB-loaded account auth state only when Redis currently has no entry ({@code SET NX}), preventing a
	 * concurrent password reset or suspension from being overwritten by stale cache-miss reads.
	 */
	void cacheAuthStateIfAbsent(UUID accountId, AccountRevocationLookup.AccountAuthState authState, Duration ttl);

	/** Reads the cached account auth state from Redis, or empty on cache miss. */
	Optional<AccountRevocationLookup.AccountAuthState> findCachedAuthState(UUID accountId);

}
