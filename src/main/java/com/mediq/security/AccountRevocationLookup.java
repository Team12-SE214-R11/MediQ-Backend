package com.mediq.security;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Port implemented by the {@code user} module so {@code security} can verify account status and {@code token_valid_after}
 * when Redis does not hold a cached revocation entry (NFR-04.6), keeping module dependencies one-directional.
 */
public interface AccountRevocationLookup {

	Optional<AccountAuthState> findAuthState(UUID accountId);

	/**
	 * The current suspension of the account, read from PostgreSQL: empty when the account is not {@code SUSPENDED}
	 * (active, deleted or unknown). Called only on the rejection path, so the Redis cache keeps its format.
	 */
	Optional<Suspension> findSuspension(UUID accountId);

	/**
	 * {@code role} is the account's current role, compared with the role claim of an Access Token. It is only kept
	 * for an active account; {@code null} means unknown.
	 */
	record AccountAuthState(boolean active, Instant tokenValidAfter, Role role) {

		public AccountAuthState {
			if (!active) {
				role = null;
			}
		}

		public AccountAuthState(boolean active, Instant tokenValidAfter) {
			this(active, tokenValidAfter, null);
		}

	}

	/** {@code until} is null for an indefinite suspension. */
	record Suspension(Instant until) {
	}

}
