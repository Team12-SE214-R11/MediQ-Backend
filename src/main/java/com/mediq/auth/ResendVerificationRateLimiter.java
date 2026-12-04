package com.mediq.auth;

import java.util.OptionalLong;
import java.util.UUID;

/** Enforces UC-AUTH-002.2 resend rate limits: 60s cooldown and max 5 resends per hour per account. */
public interface ResendVerificationRateLimiter {

	/**
	 * Checks and records an allowed resend attempt for {@code accountId}.
	 *
	 * @return empty if allowed; otherwise the remaining wait time in seconds (>= 1)
	 */
	OptionalLong checkAndRecord(UUID accountId);

}
