package com.mediq.auth;

import java.time.Duration;
import java.util.UUID;

import com.mediq.auth.dto.PasskeyChallengePurpose;

/**
 * Ephemeral Redis store for single-use 5-minute WebAuthn challenges bound to purpose, RP ID, and (for registration)
 * owning account (API-AUTH-11, API-AUTH-12, API-AUTH-13).
 */
public interface WebAuthnChallengeStore {

	/** Persists a hashed 32-byte WebAuthn challenge with explicit TTL, purpose, RP ID, and optional account binding. */
	void saveChallenge(String challengeHash, PasskeyChallengePurpose purpose, UUID accountId, String rpId, Duration ttl);

	/** Atomically validates metadata and consumes the challenge so each WebAuthn challenge is strictly single-use. */
	boolean consumeChallenge(String challengeHash, PasskeyChallengePurpose expectedPurpose, UUID expectedAccountId,
			String expectedRpId);

}
