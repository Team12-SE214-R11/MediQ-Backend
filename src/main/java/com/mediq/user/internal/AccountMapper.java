package com.mediq.user.internal;

import com.mediq.user.Account;
import com.mediq.user.UserAccountService.AccountAuthView;

/** Maps {@link Account} entities to {@code user} service/API DTO views. */
final class AccountMapper {

	private AccountMapper() {
	}

	static AccountAuthView toAuthView(Account account) {
		return new AccountAuthView(account.getId(), account.getEmail(), account.getUsername(),
				account.getDisplayName(), account.getRole(), account.getStatus(), account.isEmailVerified(),
				account.getSuspendedUntil(), account.getTokenValidAfter());
	}

}
