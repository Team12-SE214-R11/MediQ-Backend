package com.mediq.user.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.security.Role;
import com.mediq.security.AccountRevocationLookup.AccountAuthState;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.AccountConflictException;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountRepository.ExpiredSuspensionProjection;
import com.mediq.user.AccountStateConflictException;
import com.mediq.user.AccountStateConflictException.ConflictKind;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.entity.Account;
import org.hibernate.exception.ConstraintViolationException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class UserAccountServiceImpl implements UserAccountService {

	static final short MAX_CONSECUTIVE_LOGIN_FAILURES = 5;
	static final Duration LOGIN_LOCK_DURATION = Duration.ofMinutes(15);

	private static final String EMAIL_UNIQUE_INDEX = "uq_accounts_email_active";
	private static final String USERNAME_UNIQUE_INDEX = "uq_accounts_username_active";

	private static final String THUMBNAIL_FILE = "thumbnail.jpg";

	private final AccountRepository accountRepository;
	private final Clock clock;
	private final TokenRevocationStore tokenRevocationStore;
	private final StorageAdapter storage;

	public UserAccountServiceImpl(AccountRepository accountRepository, Clock clock) {
		this(accountRepository, clock, null, null);
	}

	public UserAccountServiceImpl(AccountRepository accountRepository, Clock clock,
			TokenRevocationStore tokenRevocationStore) {
		this(accountRepository, clock, tokenRevocationStore, null);
	}

	@Autowired
	public UserAccountServiceImpl(AccountRepository accountRepository, Clock clock,
			@Autowired(required = false) TokenRevocationStore tokenRevocationStore,
			@Autowired(required = false) StorageAdapter storage) {
		this.accountRepository = accountRepository;
		this.clock = clock;
		this.tokenRevocationStore = tokenRevocationStore;
		this.storage = storage;
	}

	/** Checks active email uniqueness while ignoring soft-deleted accounts. */
	@Override
	@Transactional(readOnly = true)
	public boolean existsActiveByEmail(String normalizedEmail) {
		return accountRepository.existsByEmailAndDeletedAtIsNull(normalizedEmail);
	}

	/** Checks active username uniqueness while ignoring soft-deleted accounts. */
	@Override
	@Transactional(readOnly = true)
	public boolean existsActiveByUsername(String normalizedUsername) {
		return accountRepository.existsByUsernameAndDeletedAtIsNull(normalizedUsername);
	}

	/** Persists a new {@code NORMAL_USER} and maps concurrent unique index collisions to domain conflicts. */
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

	/** Finds an active or suspended account summary by normalized email. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountAuthView> findActiveOrSuspendedByEmail(String normalizedEmail) {
		return accountRepository.findByEmailAndDeletedAtIsNull(normalizedEmail).map(AccountMapper::toAuthView);
	}

	/** Finds an active or suspended account summary by account UUID. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountAuthView> findActiveOrSuspendedById(UUID accountId) {
		return accountRepository.findByIdAndDeletedAtIsNull(accountId).map(AccountMapper::toAuthView);
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountAuthView> lockActiveOrSuspendedById(UUID accountId) {
		return accountRepository.findForUpdateByIdAndDeletedAtIsNull(accountId).map(AccountMapper::toAuthView);
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void changeDoctorRole(UUID accountId, Role role) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		Instant now = clock.instant();
		if (account.changeDoctorRole(role, now)) {
			overwriteAuthStateCacheAfterCommit(accountId,
					new AccountAuthState(account.getStatus() == AccountStatus.ACTIVE, account.getTokenValidAfter(),
							account.getRole()));
		}
	}

	/** Loads full authentication credentials and lockout state by normalized email. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountCredentialView> findCredentialsByEmail(String normalizedEmail) {
		return accountRepository.findByEmailAndDeletedAtIsNull(normalizedEmail).map(AccountMapper::toCredentialView);
	}

	/** Loads full authentication credentials and lockout state by account UUID. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountCredentialView> findCredentialsById(UUID accountId) {
		return accountRepository.findByIdAndDeletedAtIsNull(accountId).map(AccountMapper::toCredentialView);
	}

	/** Loads full authentication credentials and 2FA state for the singleton {@code ADMIN} account. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountCredentialView> findAdminCredentials() {
		return accountRepository.findFirstByRoleAndDeletedAtIsNull(Role.ADMIN).map(AccountMapper::toCredentialView);
	}

	/** Marks the target account's email as verified. */
	@Override
	@Transactional
	public void markEmailVerified(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		account.markEmailVerified();
		accountRepository.save(account);
	}

	/** Increments consecutive login failures in a dedicated transaction and locks sign-in at the 5th attempt. */
	@Override
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Optional<Instant> recordFailedLoginAttempt(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		Instant now = clock.instant();
		account.recordFailedLogin(now, MAX_CONSECUTIVE_LOGIN_FAILURES, LOGIN_LOCK_DURATION);
		accountRepository.save(account);
		return Optional.ofNullable(account.getLockedUntil());
	}

	/** Clears failed login counters and temporary lock timestamps once authentication succeeds. */
	@Override
	@Transactional
	public void clearLoginFailures(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		account.resetLoginFailures(clock.instant());
		accountRepository.save(account);
	}

	/** Updates the account password hash and optionally clears lockout and revokes existing Access Tokens. */
	@Override
	@Transactional
	public void updatePasswordHash(UUID accountId, String newPasswordHash, boolean clearLoginFailures,
			boolean revokeAccessTokens) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		Instant now = clock.instant();
		account.updatePasswordHash(newPasswordHash, now, clearLoginFailures, revokeAccessTokens);
		accountRepository.save(account);
		if (revokeAccessTokens) {
			overwriteAuthStateCache(accountId, new AccountAuthState(account.getStatus() == AccountStatus.ACTIVE, now,
					account.getRole()));
		}
	}

	/** Suspends the account and records revocation cutoffs in both PostgreSQL and Redis (BR-22, NFR-04.6). */
	@Override
	@Transactional
	public void suspendAccount(UUID accountId, Instant suspendedUntil, String reason) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		Instant now = clock.instant();
		account.suspend(suspendedUntil, reason, now);
		accountRepository.save(account);
		overwriteAuthStateCache(accountId, new AccountAuthState(false, now));
	}

	private void overwriteAuthStateCache(UUID accountId, AccountAuthState authState) {
		if (tokenRevocationStore != null) {
			tokenRevocationStore.cacheAuthState(accountId, authState);
		}
	}

	private void overwriteAuthStateCacheAfterCommit(UUID accountId, AccountAuthState authState) {
		if (tokenRevocationStore == null) {
			return;
		}
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					tokenRevocationStore.cacheAuthState(accountId, authState);
				}
			});
		}
		else {
			tokenRevocationStore.cacheAuthState(accountId, authState);
		}
	}

	/** Lists all non-deleted accounts (including {@code ADMIN}) using 1-based offset pagination (API-ADM-10). */
	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<AdminAccountView> listAdminAccounts(PageQuery query) {
		Sort sort = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.ASC, "id"));
		Page<Account> page = accountRepository.findByDeletedAtIsNull(query.toPageable(sort));
		return PaginationResponse.from(page, account -> new AdminAccountView(account.getId(), account.getDisplayName(),
				account.getUsername(), account.getRole(), account.getStatus()));
	}

	/** Loads administrative details for a non-deleted account (API-ADM-11). */
	@Override
	@Transactional(readOnly = true)
	public Optional<AdminAccountDetailView> findAdminAccountDetail(UUID accountId) {
		return accountRepository.findByIdAndDeletedAtIsNull(accountId).map(account -> {
			boolean suspended = account.getStatus() == AccountStatus.SUSPENDED;
			return new AdminAccountDetailView(account.getId(), account.getDisplayName(), account.getUsername(),
					account.getRole(), account.getStatus(), account.getEmail(), account.getCreatedAt(),
					suspended ? account.getSuspendedUntil() : null,
					suspended ? account.getSuspensionReason() : null);
		});
	}

	/**
	 * Transitions an {@code ACTIVE} account to {@code SUSPENDED} for {@code days} (or indefinitely when {@code null}),
	 * flushing DB triggers and updating Redis after commit (API-ADM-12, BR-22, NFR-04.6).
	 */
	@Override
	@Transactional
	public Instant suspendActiveAccount(UUID accountId, Integer days, String reason) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(AppException::notFound);
		if (account.getStatus() == AccountStatus.SUSPENDED) {
			throw new AccountStateConflictException(ConflictKind.ALREADY_SUSPENDED);
		}
		Instant now = clock.instant();
		Instant suspendedUntil = days == null ? null : now.plus(Duration.ofDays(days));
		account.suspend(suspendedUntil, reason, now);
		accountRepository.saveAndFlush(account);
		overwriteAuthStateCacheAfterCommit(accountId, new AccountAuthState(false, now));
		return suspendedUntil;
	}

	/**
	 * Transitions a {@code SUSPENDED} account back to {@code ACTIVE} while preserving {@code token_valid_after} and
	 * refreshing Redis after commit (API-ADM-13, BR-22).
	 */
	@Override
	@Transactional
	public void unsuspendAccount(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(AppException::notFound);
		if (account.getStatus() != AccountStatus.SUSPENDED) {
			throw new AccountStateConflictException(ConflictKind.NOT_SUSPENDED);
		}
		account.unsuspend(clock.instant());
		accountRepository.saveAndFlush(account);
		overwriteAuthStateCacheAfterCommit(accountId, new AccountAuthState(true, account.getTokenValidAfter(),
				account.getRole()));
	}

	/** Loads anonymized-safe author summaries keyed by account UUID (BR-29). */
	@Override
	@Transactional(readOnly = true)
	public Map<UUID, AuthorSummaryView> findAuthorSummariesByIds(Collection<UUID> ids) {
		if (ids == null || ids.isEmpty()) {
			return Map.of();
		}
		Map<UUID, AuthorSummaryView> result = new LinkedHashMap<>();
		for (Account account : accountRepository.findAllById(ids)) {
			boolean deleted = account.getStatus() == AccountStatus.DELETED || account.getDeletedAt() != null;
			String avatarUrl = (!deleted && account.getAvatarKey() != null && storage != null)
					? storage.publicUrl(account.getAvatarKey() + THUMBNAIL_FILE) : null;
			boolean verifiedDoctor = !deleted && account.getRole() == Role.VERIFIED_DOCTOR;
			result.put(account.getId(), new AuthorSummaryView(account.getId(), account.getUsername(),
					account.getDisplayName(), avatarUrl, verifiedDoctor));
		}
		return result;
	}

	/** Counts non-deleted {@code NORMAL_USER} and {@code VERIFIED_DOCTOR} accounts by status (API-ADM-16). */
	@Override
	@Transactional(readOnly = true)
	public AccountDashboardCounts countAccountsForDashboard() {
		return new AccountDashboardCounts(
				accountRepository.countByRoleAndStatusAndDeletedAtIsNull(Role.NORMAL_USER, AccountStatus.ACTIVE),
				accountRepository.countByRoleAndStatusAndDeletedAtIsNull(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE),
				accountRepository.countByRoleAndStatusAndDeletedAtIsNull(Role.NORMAL_USER, AccountStatus.SUSPENDED),
				accountRepository.countByRoleAndStatusAndDeletedAtIsNull(Role.VERIFIED_DOCTOR,
						AccountStatus.SUSPENDED));
	}

	/**
	 * Automatically reactivates expired {@code SUSPENDED} accounts (FR-10, BR-22) while preserving
	 * {@code token_valid_after} so pre-suspension tokens remain rejected (NFR-04.6).
	 */
	@Override
	@Transactional
	public int autoUnsuspendExpiredAccounts(int batchSize) {
		Instant now = clock.instant();
		List<ExpiredSuspensionProjection> due = accountRepository.findExpiredSuspensions(now, batchSize);
		if (due.isEmpty()) {
			return 0;
		}
		List<UUID> ids = due.stream().map(ExpiredSuspensionProjection::getId).toList();
		int updated = accountRepository.unsuspendByIds(ids, now);
		for (ExpiredSuspensionProjection row : due) {
			overwriteAuthStateCache(row.getId(), new AccountAuthState(true, row.getTokenValidAfter()));
		}
		return updated;
	}

	/** Stores the encrypted Base32 TOTP secret and activates 2FA for the account. */
	@Override
	@Transactional
	public void enableTwoFactor(UUID accountId, String encryptedTotpSecret) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		account.enableTwoFactor(encryptedTotpSecret, clock.instant());
		accountRepository.save(account);
	}

	/** Disables 2FA and removes the encrypted TOTP secret from the account. */
	@Override
	@Transactional
	public void disableTwoFactor(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new IllegalStateException("Active account not found: " + accountId));
		account.disableTwoFactor(clock.instant());
		accountRepository.save(account);
	}

	/** Inspects the PostgreSQL constraint cause chain to distinguish email vs username unique conflicts. */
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
