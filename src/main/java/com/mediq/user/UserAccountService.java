package com.mediq.user;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.Role;

/**
 * Public service contract of the {@code user} module consumed by {@code auth} and higher-layer modules without
 * exposing {@link Account} entities or repositories across module boundaries.
 */
public interface UserAccountService {

	boolean existsActiveByEmail(String normalizedEmail);

	boolean existsActiveByUsername(String normalizedUsername);

	AccountAuthView registerNormalUser(String normalizedEmail, String normalizedUsername, String displayName,
			String passwordHash);

	Optional<AccountAuthView> findActiveOrSuspendedByEmail(String normalizedEmail);

	Optional<AccountAuthView> findActiveOrSuspendedById(UUID accountId);

	Optional<AccountCredentialView> findCredentialsByEmail(String normalizedEmail);

	Optional<AccountCredentialView> findCredentialsById(UUID accountId);

	void markEmailVerified(UUID accountId);

	/**
	 * Increments consecutive failed login attempts and locks sign-in for 15 minutes once the threshold is reached
	 * (NFR-04.3). Executes in an independent transaction so the counter persists when login throws 401.
	 *
	 * @return the lock expiration instant if this failure triggered a new temporary lock
	 */
	Optional<Instant> recordFailedLoginAttempt(UUID accountId);

	/** Resets consecutive failed login counters after a complete login or password reset (UC-AUTH-003, UC-AUTH-006). */
	void clearLoginFailures(UUID accountId);

	/** Updates the account password hash and optionally clears any active brute-force lockout (NFR-04.1). */
	void updatePasswordHash(UUID accountId, String newPasswordHash, boolean clearLoginFailures);

	/** Persists the encrypted TOTP secret and activates 2FA on the account (UC-AUTH-007.1). */
	void enableTwoFactor(UUID accountId, String encryptedTotpSecret);

	/** Deactivates 2FA and clears the stored TOTP secret (UC-AUTH-007.1). */
	void disableTwoFactor(UUID accountId);

	record AccountAuthView(UUID id, String email, String username, String displayName, Role role,
			AccountStatus status, boolean emailVerified, Instant suspendedUntil, Instant tokenValidAfter) {
	}

	/** Credential and lockout projection restricted to authentication workflows. */
	record AccountCredentialView(UUID id, String email, String username, String displayName, Role role,
			AccountStatus status, boolean emailVerified, boolean twoFactorEnabled, String totpSecret,
			String passwordHash, short failedLoginCount, Instant lockedUntil, Instant suspendedUntil,
			Instant tokenValidAfter) {
	}

}
