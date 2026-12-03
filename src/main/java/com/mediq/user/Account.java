package com.mediq.user;

import java.time.Instant;
import java.util.UUID;

import com.mediq.security.Role;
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

	public void markEmailVerified() {
		this.emailVerified = true;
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
