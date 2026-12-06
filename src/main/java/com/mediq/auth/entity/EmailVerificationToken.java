package com.mediq.auth.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Single-use email verification token mapped to {@code email_verification_tokens} .
 * Only the SHA-256 hex digest is persisted; the raw Base64URL token travels via email only.
 */
@Entity
@Table(name = "email_verification_tokens")
public class EmailVerificationToken {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(name = "account_id", nullable = false)
	private UUID accountId;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "token_hash", nullable = false, length = 64, columnDefinition = "char(64)")
	private String tokenHash;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "used_at")
	private Instant usedAt;

	protected EmailVerificationToken() {
	}

	public static EmailVerificationToken issue(UUID accountId, String tokenHash, Instant now, Instant expiresAt) {
		EmailVerificationToken token = new EmailVerificationToken();
		token.accountId = accountId;
		token.tokenHash = tokenHash;
		token.createdAt = now;
		token.expiresAt = expiresAt;
		return token;
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public String getTokenHash() {
		return tokenHash;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUsedAt() {
		return usedAt;
	}

}
