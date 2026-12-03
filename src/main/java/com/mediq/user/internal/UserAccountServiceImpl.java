package com.mediq.user.internal;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import com.mediq.user.Account;
import com.mediq.user.AccountConflictException;
import com.mediq.user.AccountRepository;
import com.mediq.user.UserAccountService;
import org.hibernate.exception.ConstraintViolationException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAccountServiceImpl implements UserAccountService {

	private static final String EMAIL_UNIQUE_INDEX = "uq_accounts_email_active";
	private static final String USERNAME_UNIQUE_INDEX = "uq_accounts_username_active";

	private final AccountRepository accountRepository;
	private final Clock clock;

	public UserAccountServiceImpl(AccountRepository accountRepository, Clock clock) {
		this.accountRepository = accountRepository;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean existsActiveByEmail(String normalizedEmail) {
		return accountRepository.existsByEmailAndDeletedAtIsNull(normalizedEmail);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean existsActiveByUsername(String normalizedUsername) {
		return accountRepository.existsByUsernameAndDeletedAtIsNull(normalizedUsername);
	}

	@Override
	@Transactional
	public AccountAuthView registerNormalUser(String normalizedEmail, String normalizedUsername, String displayName,
			String passwordHash) {
		Account account = Account.createNormalUser(normalizedEmail, normalizedUsername, displayName, passwordHash,
				clock.instant());
		try {
			Account saved = accountRepository.saveAndFlush(account);
			return AccountMapper.toAuthView(saved);
		}
		catch (DataIntegrityViolationException ex) {
			AccountConflictException.ConflictField conflict = identifyUniqueConflict(ex);
			if (conflict != null) {
				throw new AccountConflictException(conflict);
			}
			throw ex;
		}
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<AccountAuthView> findActiveOrSuspendedByEmail(String normalizedEmail) {
		return accountRepository.findByEmailAndDeletedAtIsNull(normalizedEmail).map(AccountMapper::toAuthView);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<AccountAuthView> findActiveOrSuspendedById(UUID accountId) {
		return accountRepository.findByIdAndDeletedAtIsNull(accountId).map(AccountMapper::toAuthView);
	}

	@Override
	@Transactional
	public void markEmailVerified(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		account.markEmailVerified();
		accountRepository.save(account);
	}

	private static AccountConflictException.ConflictField identifyUniqueConflict(DataIntegrityViolationException ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
				String name = cve.getConstraintName().toLowerCase();
				if (name.contains(EMAIL_UNIQUE_INDEX)) {
					return AccountConflictException.ConflictField.EMAIL;
				}
				if (name.contains(USERNAME_UNIQUE_INDEX)) {
					return AccountConflictException.ConflictField.USERNAME;
				}
			}
			if (cause.getMessage() != null) {
				String msg = cause.getMessage().toLowerCase();
				if (msg.contains(EMAIL_UNIQUE_INDEX)) {
					return AccountConflictException.ConflictField.EMAIL;
				}
				if (msg.contains(USERNAME_UNIQUE_INDEX)) {
					return AccountConflictException.ConflictField.USERNAME;
				}
			}
		}
		return null;
	}

}
