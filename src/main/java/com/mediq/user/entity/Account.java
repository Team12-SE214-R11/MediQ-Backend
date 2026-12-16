package com.mediq.user.entity;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * User account entity mapped to {@code accounts}.
 * Soft delete is handled explicitly via {@code status = DELETED} and {@code deletedAt}.
 */
@Entity
@Table(name = "accounts")
public class Account {

	/** Author name shown for deleted members (BR-26); required by {@code chk_accounts_deleted_scrubbed}. */
	public static final String DELETED_DISPLAY_NAME = "Deleted MediQ user";

	/** Generic username of a deleted account (BR-25b); free of personal data and not unique among deleted rows. */
	public static final String DELETED_USERNAME = "deleted_user";

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(length = 254)
	private String email;

	@Column(nullable = false, length = 50)
	private String username;

	@Column(name = "display_name", nullable = false, length = 100)
	private String displayName;

	@Column(length = 500)
	private String bio;

	@Column(name = "avatar_key", length = 255)
	private String avatarKey;

	@Column(name = "password_hash", length = 255)
	private String passwordHash;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private Role role = Role.NORMAL_USER;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AccountStatus status = AccountStatus.ACTIVE;

	@Column(name = "email_verified", nullable = false)
	private boolean emailVerified = false;

	@Column(name = "suspended_until")
	private Instant suspendedUntil;

	@Column(name = "suspension_reason", length = 1000)
	private String suspensionReason;

	@Column(name = "token_valid_after")
	private Instant tokenValidAfter;

	@Column(name = "two_factor_enabled", nullable = false)
	private boolean twoFactorEnabled = false;

	@Column(name = "totp_secret", length = 255)
	private String totpSecret;

	@Column(name = "failed_login_count", nullable = false)
	private short failedLoginCount = 0;

	@Column(name = "locked_until")
	private Instant lockedUntil;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	protected Account() {
	}

	/** Creates an unverified {@code NORMAL_USER} account with initial {@code ACTIVE} status (UC-AUTH-001). */
	public static Account createNormalUser(String normalizedEmail, String normalizedUsername, String displayName,
			String passwordHash, Instant now) {
		Account account = new Account();
		account.email = normalizedEmail;
		account.username = normalizedUsername;
		account.displayName = displayName;
		account.passwordHash = passwordHash;
		account.role = Role.NORMAL_USER;
		account.status = AccountStatus.ACTIVE;
		account.emailVerified = false;
		account.twoFactorEnabled = false;
		account.failedLoginCount = 0;
		account.createdAt = now;
		return account;
	}

	/** Marks the account email as verified after token consumption (UC-AUTH-002.1). */
	public void markEmailVerified() {
		this.emailVerified = true;
	}

	/** Returns whether temporary brute-force sign-in lock is active at {@code now}. */
	public boolean isLoginLockedAt(Instant now) {
		return lockedUntil != null && lockedUntil.isAfter(now);
	}

	/**
	 * Increments consecutive failed login attempts and activates temporary sign-in lock at {@code maxFailures}
	 * (NFR-04.3). Expired previous lockouts start a fresh window so one mistake does not immediately re-lock.
	 */
	public void recordFailedLogin(Instant now, short maxFailures, Duration lockDuration) {
		if (lockedUntil != null && !lockedUntil.isAfter(now)) {
			failedLoginCount = 0;
			lockedUntil = null;
		}
		failedLoginCount = (short) (failedLoginCount + 1);
		if (failedLoginCount >= maxFailures) {
			lockedUntil = now.plus(lockDuration);
		}
		updatedAt = now;
	}

	/** Clears consecutive failed login counters and temporary lock state after successful login or reset. */
	public void resetLoginFailures(Instant now) {
		if (failedLoginCount != 0 || lockedUntil != null) {
			failedLoginCount = 0;
			lockedUntil = null;
			updatedAt = now;
		}
	}

	/** Replaces the stored password hash and optionally resets lockout state and revokes active tokens. */
	public void updatePasswordHash(String passwordHash, Instant now, boolean clearLoginFailures,
			boolean revokeAccessTokens) {
		this.passwordHash = passwordHash;
		this.updatedAt = now;
		if (clearLoginFailures) {
			this.failedLoginCount = 0;
			this.lockedUntil = null;
		}
		if (revokeAccessTokens) {
			this.tokenValidAfter = now;
		}
	}

	/** Transitions the account to {@code SUSPENDED} and advances {@code tokenValidAfter} (BR-22, NFR-04.6). */
	public void suspend(Instant suspendedUntil, String reason, Instant now) {
		this.status = AccountStatus.SUSPENDED;
		this.suspendedUntil = suspendedUntil;
		this.suspensionReason = reason;
		this.tokenValidAfter = now;
		this.updatedAt = now;
	}

	/** Reactivates a {@code SUSPENDED} account while preserving {@code tokenValidAfter} (BR-22, NFR-04.6). */
	public void unsuspend(Instant now) {
		this.status = AccountStatus.ACTIVE;
		this.suspendedUntil = null;
		this.suspensionReason = null;
		this.updatedAt = now;
	}

	/**
	 * Anonymises and deletes the account in one step (BR-24, BR-25): the row stays so authored content keeps a stable
	 * author, but every personal field is scrubbed to satisfy {@code chk_accounts_deleted_scrubbed}. Email and username
	 * are released because the unique indexes only cover rows with {@code deleted_at IS NULL}.
	 */
	public void markDeleted(Instant now) {
		this.status = AccountStatus.DELETED;
		this.deletedAt = now;
		this.email = null;
		this.passwordHash = null;
		this.totpSecret = null;
		this.twoFactorEnabled = false;
		this.bio = null;
		this.avatarKey = null;
		this.displayName = DELETED_DISPLAY_NAME;
		this.username = DELETED_USERNAME;
		this.suspendedUntil = null;
		this.suspensionReason = null;
		this.lockedUntil = null;
		this.failedLoginCount = 0;
		this.tokenValidAfter = now;
		this.updatedAt = now;
	}

	/**
	 * Grants or removes the doctor role when an Admin decides on a verification (BR-04). ADMIN never changes. A real
	 * change advances {@code tokenValidAfter}: the role is a JWT claim, so an Access Token issued before the change
	 * would otherwise keep the old role until it expires. The client then refreshes and gets the new role.
	 *
	 * <p>A token's {@code iat} has a resolution of one second and the filter refuses {@code iat <= tokenValidAfter}.
	 * The cutoff is therefore the whole second before the change: tokens of earlier seconds are revoked, while the
	 * token a client gets by refreshing right after the change is not refused for sharing its second. Only a token
	 * issued in the very same second as the decision survives with the old role, for at most its 15 minutes.
	 *
	 * @return whether the role changed
	 */
	public boolean changeDoctorRole(Role role, Instant now) {
		if (this.role == Role.ADMIN || role == Role.ADMIN) {
			throw new IllegalStateException("The ADMIN role is immutable");
		}
		if (this.role == role) {
			return false;
		}
		this.role = role;
		Instant cutoff = now.truncatedTo(ChronoUnit.SECONDS).minusSeconds(1);
		if (this.tokenValidAfter == null || cutoff.isAfter(this.tokenValidAfter)) {
			this.tokenValidAfter = cutoff;
		}
		this.updatedAt = now;
		return true;
	}

	/** Replaces the public display name (UC-USR-001.2). Callers pass an already validated, trimmed value. */
	public void changeDisplayName(String displayName) {
		this.displayName = displayName;
	}

	/** Replaces the bio; an empty string means the member cleared it (UC-USR-001.2). */
	public void changeBio(String bio) {
		this.bio = bio;
	}

	/**
	 * Points the account at a new avatar object prefix and returns the previous prefix, or null when there was none
	 * (UC-USR-003.1).
	 */
	public String replaceAvatarKey(String avatarKey) {
		String previous = this.avatarKey;
		this.avatarKey = avatarKey;
		return previous;
	}

	/** Enables TOTP 2FA using an application-layer encrypted Base32 secret (UC-AUTH-007.1). */
	public void enableTwoFactor(String encryptedTotpSecret, Instant now) {
		this.totpSecret = encryptedTotpSecret;
		this.twoFactorEnabled = true;
		this.updatedAt = now;
	}

	/** Disables TOTP 2FA and wipes the stored secret (UC-AUTH-007.1). */
	public void disableTwoFactor(Instant now) {
		this.twoFactorEnabled = false;
		this.totpSecret = null;
		this.updatedAt = now;
	}

	public UUID getId() {
		return id;
	}

	public String getEmail() {
		return email;
	}

	public String getUsername() {
		return username;
	}

	public String getDisplayName() {
		return displayName;
	}

	public String getBio() {
		return bio;
	}

	public String getAvatarKey() {
		return avatarKey;
	}

	public String getPasswordHash() {
		return passwordHash;
	}

	public Role getRole() {
		return role;
	}

	public AccountStatus getStatus() {
		return status;
	}

	public boolean isEmailVerified() {
		return emailVerified;
	}

	public Instant getSuspendedUntil() {
		return suspendedUntil;
	}

	public String getSuspensionReason() {
		return suspensionReason;
	}

	public Instant getTokenValidAfter() {
		return tokenValidAfter;
	}

	public boolean isTwoFactorEnabled() {
		return twoFactorEnabled;
	}

	public String getTotpSecret() {
		return totpSecret;
	}

	public short getFailedLoginCount() {
		return failedLoginCount;
	}

	public Instant getLockedUntil() {
		return lockedUntil;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public Instant getDeletedAt() {
		return deletedAt;
	}

}
