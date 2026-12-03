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

	record AccountAuthState(boolean active, Instant tokenValidAfter) {
	}

}
