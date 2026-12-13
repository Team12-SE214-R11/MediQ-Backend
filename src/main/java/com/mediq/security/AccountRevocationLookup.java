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

	record AccountAuthState(boolean active, Instant tokenValidAfter) {
	}

	/** {@code until} is null for an indefinite suspension. */
	record Suspension(Instant until) {
	}

}
