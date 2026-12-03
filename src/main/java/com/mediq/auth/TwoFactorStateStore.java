package com.mediq.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Ephemeral Redis-backed state for 2FA setup secrets and single-use 5-minute login challenges (API-AUTH-09,
 * API-AUTH-10, OpenAPI {@code PendingTwoFactorResponse}).
 */
public interface TwoFactorStateStore {

	/** Stores an encrypted temporary TOTP secret awaiting {@code ENABLE} confirmation for {@code accountId}. */
	void savePendingSetupSecret(UUID accountId, String encryptedSecret, Duration ttl);

	/** Retrieves the temporary encrypted TOTP setup secret if not yet expired or cleared. */
	Optional<String> findPendingSetupSecret(UUID accountId);

	/** Deletes the temporary setup secret after successful activation. */
	void clearPendingSetupSecret(UUID accountId);

	/** Persists a hashed 5-minute login challenge bound to {@code accountId} with failure count 0. */
	void saveLoginChallenge(String challengeTokenHash, UUID accountId, Duration ttl);

	/** Resolves the account UUID bound to an unexpired 2FA login challenge. */
	Optional<UUID> findLoginChallengeAccountId(String challengeTokenHash);

	/** Increments consecutive wrong TOTP attempts for this challenge and returns the updated count. */
	long incrementLoginChallengeFailures(String challengeTokenHash);

	/** Atomically deletes and claims a login challenge so concurrent requests cannot consume it twice. */
	boolean consumeLoginChallenge(String challengeTokenHash);

}
