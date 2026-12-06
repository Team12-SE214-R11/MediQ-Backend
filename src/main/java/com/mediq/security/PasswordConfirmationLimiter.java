package com.mediq.security;

import java.util.OptionalLong;
import java.util.UUID;

/**
 * Limits attempts to confirm the current password on sensitive actions: changing the password and deleting the
 * account. The count is per account and shared by both actions. It is separate from the sign-in lock (NFR-04.3), so a
 * stolen access token cannot be used to lock the owner out of signing in.
 */
public interface PasswordConfirmationLimiter {

	/**
	 * Counts this attempt <b>before</b> the password is compared. The count is atomic, so parallel requests cannot
	 * all pass the check while the counter is still below the limit.
	 *
	 * @return empty when the attempt may go on; otherwise the seconds (at least 1) until the block ends
	 */
	OptionalLong registerAttempt(UUID accountId);

	/** Forgets earlier attempts once the right password is entered. */
	void reset(UUID accountId);

}
