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
 * Persisted Refresh Token session record mapped to {@code refresh_tokens} (NFR-04.5).
 * Only the SHA-256 hex digest is stored; all rotated tokens of the same login share {@code familyId}.
 */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(name = "account_id", nullable = false)
	private UUID accountId;

	@Column(name = "family_id", nullable = false)
	private UUID familyId;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "token_hash", nullable = false, length = 64, columnDefinition = "char(64)")
	private String tokenHash;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	@Column(name = "ip_address", length = 45)
	private String ipAddress;

	@Column(name = "user_agent", length = 255)
	private String userAgent;

	protected RefreshToken() {
	}

	public static RefreshToken issue(UUID accountId, UUID familyId, String tokenHash, Instant createdAt,
			Instant expiresAt, String ipAddress, String userAgent) {
		RefreshToken token = new RefreshToken();
		token.accountId = accountId;
		token.familyId = familyId;
		token.tokenHash = tokenHash;
		token.createdAt = createdAt;
		token.expiresAt = expiresAt;
		token.ipAddress = ipAddress;
		token.userAgent = userAgent;
		return token;
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public UUID getFamilyId() {
		return familyId;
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

	public Instant getRevokedAt() {
		return revokedAt;
	}

	public String getIpAddress() {
		return ipAddress;
	}

	public String getUserAgent() {
		return userAgent;
	}

	public boolean isRevoked() {
		return revokedAt != null;
	}

}
