package com.mediq.verification.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Private license document metadata mapped to {@code license_files} (CLASS-02, NFR-06.13, BR-33).
 */
@Entity
@Table(name = "license_files")
public class LicenseFile {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "verification_id", nullable = false, updatable = false)
	private UUID verificationId;

	@Column(name = "object_key", nullable = false, updatable = false, length = 255)
	private String objectKey;

	@Column(name = "original_filename", length = 255)
	private String originalFilename;

	@Column(name = "mime_type", nullable = false, updatable = false, length = 50)
	private String mimeType;

	@Column(name = "size_bytes", nullable = false, updatable = false)
	private long sizeBytes;

	@Column(name = "uploaded_at", nullable = false, updatable = false)
	private Instant uploadedAt;

	@Column(name = "purged_at")
	private Instant purgedAt;

	protected LicenseFile() {
	}

	/** Creates a license file attachment record stored in the {@code mediq-private} bucket. */
	public LicenseFile(UUID verificationId, String objectKey, String originalFilename, String mimeType, long sizeBytes,
			Instant uploadedAt) {
		this.verificationId = Objects.requireNonNull(verificationId, "verificationId");
		this.objectKey = Objects.requireNonNull(objectKey, "objectKey");
		this.originalFilename = originalFilename;
		this.mimeType = Objects.requireNonNull(mimeType, "mimeType");
		this.sizeBytes = sizeBytes;
		this.uploadedAt = Objects.requireNonNull(uploadedAt, "uploadedAt");
	}

	public UUID getId() {
		return id;
	}

	public UUID getVerificationId() {
		return verificationId;
	}

	public String getObjectKey() {
		return objectKey;
	}

	public String getOriginalFilename() {
		return originalFilename;
	}

	public String getMimeType() {
		return mimeType;
	}

	public long getSizeBytes() {
		return sizeBytes;
	}

	public Instant getUploadedAt() {
		return uploadedAt;
	}

	public Instant getPurgedAt() {
		return purgedAt;
	}

}
