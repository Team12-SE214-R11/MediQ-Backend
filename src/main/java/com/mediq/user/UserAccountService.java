package com.mediq.user;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.security.Role;

/**
 * Public service contract of the {@code user} module consumed by {@code auth} and higher-layer modules without
 * exposing {@link Account} entities or repositories across module boundaries.
 */
/** Cross-module boundary exposing account lifecycle, credential, and lockout operations for {@code auth}. */
public interface UserAccountService {

	/** Checks whether an active (non-deleted) account already owns {@code normalizedEmail}. */
	boolean existsActiveByEmail(String normalizedEmail);

	/** Checks whether an active (non-deleted) account already owns {@code normalizedUsername}. */
	boolean existsActiveByUsername(String normalizedUsername);

	/** Creates and flushes a new unverified {@code NORMAL_USER} account, translating unique index conflicts. */
	AccountAuthView registerNormalUser(String normalizedEmail, String normalizedUsername, String displayName,
			String passwordHash);

	/** Loads a non-deleted account summary by normalized email for registration/verification workflows. */
	Optional<AccountAuthView> findActiveOrSuspendedByEmail(String normalizedEmail);

	/** Loads a non-deleted account summary by ID for verification workflows. */
	Optional<AccountAuthView> findActiveOrSuspendedById(UUID accountId);

	/** Locks the non-deleted account in the caller's transaction before committing an account-scoped write. */
	Optional<AccountAuthView> lockActiveOrSuspendedById(UUID accountId);

	/**
	 * Sets NORMAL_USER or VERIFIED_DOCTOR in the caller's transaction. The caller holds the lock of
	 * {@link #lockActiveOrSuspendedById}.
	 */
	void changeDoctorRole(UUID accountId, Role role);

	/** Loads credential, lockout, and 2FA state by normalized email for sign-in and password recovery. */
	Optional<AccountCredentialView> findCredentialsByEmail(String normalizedEmail);

	/** Loads credential, lockout, and 2FA state by ID for authenticated auth workflows and challenge verification. */
	Optional<AccountCredentialView> findCredentialsById(UUID accountId);

	/** Loads credential and 2FA state for the system {@code ADMIN} account, if present. */
	Optional<AccountCredentialView> findAdminCredentials();

	/** Marks the account's email address as verified after one-time token validation. */
	void markEmailVerified(UUID accountId);

	/**
	 * Increments consecutive failed login attempts and locks sign-in for 15 minutes once the threshold is reached
	 * (NFR-04.3). Executes in an independent transaction so the counter persists when login throws 401.
	 *
	 * @return the lock expiration instant if this failure triggered a new temporary lock
	 */
	Optional<Instant> recordFailedLoginAttempt(UUID accountId);

	/** Resets consecutive failed login counters after a complete login or password reset (UC-AUTH-003, UC-AUTH-006). */
	void clearLoginFailures(UUID accountId);

	/** Updates the account password hash and optionally clears any active brute-force lockout (NFR-04.1). */
	default void updatePasswordHash(UUID accountId, String newPasswordHash, boolean clearLoginFailures) {
		updatePasswordHash(accountId, newPasswordHash, clearLoginFailures, false);
	}

	/**
	 * Updates the account password hash, optionally clears brute-force lockout, and optionally sets
	 * {@code tokenValidAfter} + Redis cutoff to invalidate existing Access Tokens (UC-AUTH-006).
	 */
	void updatePasswordHash(UUID accountId, String newPasswordHash, boolean clearLoginFailures,
			boolean revokeAccessTokens);

	/** Suspends an account and immediately invalidates its active Access Tokens in DB and Redis (BR-22, NFR-04.6). */
	void suspendAccount(UUID accountId, Instant suspendedUntil, String reason);

	/** Lists all non-deleted accounts (including {@code ADMIN}) using 1-based offset pagination (API-ADM-10). */
	PaginationResponse<AdminAccountView> listAdminAccounts(PageQuery query);

	/** Loads administrative details for a non-deleted account (API-ADM-11). */
	Optional<AdminAccountDetailView> findAdminAccountDetail(UUID accountId);

	/**
	 * Transitions an {@code ACTIVE} account to {@code SUSPENDED} for {@code days} (or indefinitely when {@code null}),
	 * revoking active tokens in DB and refreshing Redis after commit (API-ADM-12, BR-22, NFR-04.6).
	 *
	 * @return computed {@code suspendedUntil} timestamp, or {@code null} for indefinite suspension
	 */
	Instant suspendActiveAccount(UUID accountId, Integer days, String reason);

	/**
	 * Transitions a {@code SUSPENDED} account back to {@code ACTIVE} while preserving {@code token_valid_after} and
	 * refreshing Redis after commit (API-ADM-13, BR-22).
	 */
	void unsuspendAccount(UUID accountId);

	/** Reactivates up to {@code batchSize} expired suspended accounts without clearing {@code tokenValidAfter}. */
	int autoUnsuspendExpiredAccounts(int batchSize);

	/** Loads anonymized-safe author summaries keyed by account UUID (including {@code DELETED} accounts, BR-29). */
	Map<UUID, AuthorSummaryView> findAuthorSummariesByIds(Collection<UUID> ids);

	/** Counts non-deleted {@code NORMAL_USER} and {@code VERIFIED_DOCTOR} accounts by {@code ACTIVE}/{@code SUSPENDED}. */
	AccountDashboardCounts countAccountsForDashboard();

	/** Persists the encrypted TOTP secret and activates 2FA on the account (UC-AUTH-007.1). */
	void enableTwoFactor(UUID accountId, String encryptedTotpSecret);

	/** Deactivates 2FA and clears the stored TOTP secret (UC-AUTH-007.1). */
	void disableTwoFactor(UUID accountId);

	record AccountAuthView(UUID id, String email, String username, String displayName, Role role,
			AccountStatus status, boolean emailVerified, Instant suspendedUntil, Instant tokenValidAfter) {
	}

	/** Credential and lockout projection restricted to authentication workflows. */
	record AccountCredentialView(UUID id, String email, String username, String displayName, Role role,
			AccountStatus status, boolean emailVerified, boolean twoFactorEnabled, String totpSecret,
			String passwordHash, short failedLoginCount, Instant lockedUntil, Instant suspendedUntil,
			Instant tokenValidAfter) {
	}

	/** Summary projection of a non-deleted account for admin listing (API-ADM-10). */
	record AdminAccountView(UUID id, String displayName, String username, Role role, AccountStatus status) {
	}

	/** Detailed projection of a non-deleted account for admin inspection (API-ADM-11). */
	record AdminAccountDetailView(UUID id, String displayName, String username, Role role, AccountStatus status,
			String email, Instant createdAt, Instant suspendedUntil, String suspensionReason) {
	}

	/** Author summary projection for moderation/report rendering (OpenAPI {@code AuthorSummary}). */
	record AuthorSummaryView(UUID id, String username, String displayName, String avatarUrl, boolean verifiedDoctor) {
	}

	/** Account counts grouped by status and role for the admin dashboard (API-ADM-16). */
	record AccountDashboardCounts(long activeNormalUsers, long activeVerifiedDoctors, long suspendedNormalUsers,
			long suspendedVerifiedDoctors) {
	}

}
