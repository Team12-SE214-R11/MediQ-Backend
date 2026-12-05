package com.mediq.auth.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Persisted FIDO2/WebAuthn Passkey public credential mapped to {@code passkeys} (NFR-06.13, UC-AUTH-008/011).
 */
@Entity
@Table(name = "passkeys")
public class Passkey {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(name = "account_id", nullable = false)
	private UUID accountId;

	@Column(name = "name", nullable = false, length = 50)
	private String name;

	@Column(name = "credential_id", nullable = false, length = 255)
	private String credentialId;

	@Column(name = "public_key", nullable = false, columnDefinition = "text")
	private String publicKey;

	@Column(name = "sign_count", nullable = false)
	private long signCount;

	@Column(name = "aaguid", length = 36)
	private String aaguid;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "last_used_at")
	private Instant lastUsedAt;

	protected Passkey() {
	}

	/** Creates a newly registered Passkey credential bound to {@code accountId}. */
	public static Passkey register(UUID accountId, String name, String credentialId, String publicKey, long signCount,
			String aaguid, Instant createdAt) {
		Passkey passkey = new Passkey();
		passkey.accountId = accountId;
		passkey.name = name;
		passkey.credentialId = credentialId;
		passkey.publicKey = publicKey;
		passkey.signCount = signCount;
		passkey.aaguid = aaguid;
		passkey.createdAt = createdAt;
		return passkey;
	}

	/** Updates the user-visible device label after trim/length validation (UC-AUTH-011.2). */
	public void rename(String name) {
		this.name = name;
	}

	/** Advances stored signature counter and last-used timestamp after a verified login assertion (SD-AUTH-04). */
	public void recordAssertion(long signCount, Instant usedAt) {
		this.signCount = signCount;
		this.lastUsedAt = usedAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public String getName() {
		return name;
	}

	public String getCredentialId() {
		return credentialId;
	}

	public String getPublicKey() {
		return publicKey;
	}

	public long getSignCount() {
		return signCount;
	}

	public String getAaguid() {
		return aaguid;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getLastUsedAt() {
		return lastUsedAt;
	}

}
