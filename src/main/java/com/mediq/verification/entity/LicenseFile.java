package com.mediq.verification.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

/**
 * Metadata of one evidence image in the private bucket ({@code license_files}). The object key stays on the server
 * and is never part of any response (NFR-04.12).
 */
@Entity
@Table(name = "license_files")
public class LicenseFile {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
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

	@Generated
	@Column(name = "uploaded_at", nullable = false, insertable = false, updatable = false)
	private Instant uploadedAt;

	@Column(name = "purged_at")
	private Instant purgedAt;

	protected LicenseFile() {
	}

	public LicenseFile(UUID verificationId, String objectKey, String originalFilename, String mimeType,
			long sizeBytes) {
		this.verificationId = Objects.requireNonNull(verificationId, "verificationId");
		this.objectKey = Objects.requireNonNull(objectKey, "objectKey");
		this.originalFilename = originalFilename;
		this.mimeType = Objects.requireNonNull(mimeType, "mimeType");
		this.sizeBytes = sizeBytes;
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
