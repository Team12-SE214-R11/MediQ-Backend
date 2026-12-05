package com.mediq.security;

import java.util.OptionalLong;
import java.util.UUID;

/**
 * Limits wrong "enter your current password" attempts on sensitive actions: changing the password and deleting the
 * account. The count is per account and shared by both actions. It is separate from the sign-in lock (NFR-04.3), so a
 * stolen access token cannot be used to lock the owner out of signing in.
 */
public interface PasswordConfirmationLimiter {

	/** @return empty when another attempt is allowed; otherwise the seconds (at least 1) until the block ends */
	OptionalLong retryAfterSeconds(UUID accountId);

	/** Counts one wrong password. The window starts at the first wrong password. */
	void recordFailure(UUID accountId);

	/** Forgets earlier wrong passwords once the right one is entered. */
	void reset(UUID accountId);

}
