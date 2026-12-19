package com.mediq.auth;

import java.util.OptionalLong;

/** Enforces the 60s cooldown and 5 resends per hour (UC-AUTH-002.2) even for unregistered addresses. */
public interface ResendVerificationRateLimiter {

	/**
	 * Checks and records an allowed attempt using the same normalized email as the account lookup.
	 *
	 * @return empty if allowed; otherwise the remaining wait time in seconds (>= 1)
	 */
	OptionalLong checkAndRecord(String normalizedEmail);

}
