package com.mediq.user.internal;

import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authoritative PostgreSQL lookup for account status and {@code token_valid_after} on Redis cache misses (NFR-04.6).
 */
@Component
public class AccountRevocationLookupImpl implements AccountRevocationLookup {

	private final AccountRepository accountRepository;

	/** Creates a database-backed account auth state lookup. */
	public AccountRevocationLookupImpl(AccountRepository accountRepository) {
		this.accountRepository = accountRepository;
	}

	/** Reads live DB account status and {@code token_valid_after} cutoff for stateless token validation. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountAuthState> findAuthState(UUID accountId) {
		return accountRepository.findById(accountId)
			.map(account -> new AccountAuthState(account.getStatus() == AccountStatus.ACTIVE,
					account.getTokenValidAfter()));
	}

}
