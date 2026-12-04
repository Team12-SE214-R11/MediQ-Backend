package com.mediq.user.internal;

import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Database fallback for {@code JwtBlacklistFilter} when Redis does not cache a revocation cutoff (NFR-04.6). */
@Component
public class AccountRevocationLookupImpl implements AccountRevocationLookup {

	private final AccountRepository accountRepository;

	public AccountRevocationLookupImpl(AccountRepository accountRepository) {
		this.accountRepository = accountRepository;
	}

	/** Reads live DB account status and {@code tokenValidAfter} cutoff for stateless token validation. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountAuthState> findAuthState(UUID accountId) {
		return accountRepository.findById(accountId)
			.map(account -> new AccountAuthState(account.getStatus() == AccountStatus.ACTIVE,
					account.getTokenValidAfter()));
	}

}
