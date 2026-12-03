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

	void markEmailVerified(UUID accountId);

	record AccountAuthView(UUID id, String email, String username, String displayName, Role role,
			AccountStatus status, boolean emailVerified, Instant suspendedUntil, Instant tokenValidAfter) {
	}

}
