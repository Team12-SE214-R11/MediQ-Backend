package com.mediq.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Ephemeral Redis-backed state for 2FA setup secrets and single-use 5-minute login challenges (API-AUTH-09,
 * API-AUTH-10, OpenAPI {@code PendingTwoFactorResponse}).
 */
public interface TwoFactorStateStore {

	void savePendingSetupSecret(UUID accountId, String encryptedSecret, Duration ttl);

	Optional<String> findPendingSetupSecret(UUID accountId);

	void clearPendingSetupSecret(UUID accountId);

	void saveLoginChallenge(String challengeTokenHash, UUID accountId, Duration ttl);

	Optional<UUID> findLoginChallengeAccountId(String challengeTokenHash);

	/** Increments consecutive wrong TOTP attempts for this challenge and returns the updated count. */
	long incrementLoginChallengeFailures(String challengeTokenHash);

	/** Atomically deletes and claims a login challenge so concurrent requests cannot consume it twice. */
	boolean consumeLoginChallenge(String challengeTokenHash);

}
