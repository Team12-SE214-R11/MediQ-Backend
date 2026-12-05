package com.mediq.user.internal;

import com.mediq.user.entity.Account;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.user.UserAccountService.AccountCredentialView;

/** Maps {@link Account} entities to {@code user} service/API DTO views. */
final class AccountMapper {

	private AccountMapper() {
	}

	/** Projects an {@link Account} to the non-credential view used during sign-up and email verification. */
	static AccountAuthView toAuthView(Account account) {
		return new AccountAuthView(account.getId(), account.getEmail(), account.getUsername(),
				account.getDisplayName(), account.getRole(), account.getStatus(), account.isEmailVerified(),
				account.getSuspendedUntil(), account.getTokenValidAfter());
	}

	/** Projects an {@link Account} to the credential view needed for login, password updates, and 2FA checks. */
	static AccountCredentialView toCredentialView(Account account) {
		return new AccountCredentialView(account.getId(), account.getEmail(), account.getUsername(),
				account.getDisplayName(), account.getRole(), account.getStatus(), account.isEmailVerified(),
				account.isTwoFactorEnabled(), account.getTotpSecret(), account.getPasswordHash(),
				account.getFailedLoginCount(), account.getLockedUntil(), account.getSuspendedUntil(),
				account.getTokenValidAfter());
	}

}
