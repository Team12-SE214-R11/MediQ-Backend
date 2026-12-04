package com.mediq.content.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

@Entity
@Table(name = "images")
public class Image {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "uploader_id", nullable = false, updatable = false)
	private UUID uploaderId;

	@Enumerated(EnumType.STRING)
	@Column(name = "owner_type", length = 50)
	private OwnerType ownerType;

	@Column(name = "owner_id")
	private UUID ownerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 16)
	private Status status = Status.PENDING;

	@Column(name = "original_key", nullable = false, updatable = false, length = 255)
	private String originalKey;

	@Column(name = "display_key", nullable = false, updatable = false, length = 255)
	private String displayKey;

	@Column(name = "thumbnail_key", nullable = false, updatable = false, length = 255)
	private String thumbnailKey;

	@Column(name = "mime_type", nullable = false, updatable = false, length = 30)
	private String mimeType;

	@Column(name = "size_bytes", nullable = false, updatable = false)
	private long sizeBytes;

	@Generated
	@Column(name = "uploaded_at", nullable = false, insertable = false, updatable = false)
	private Instant uploadedAt;

	@Column(name = "detached_at")
	private Instant detachedAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	protected Image() {
	}

	public Image(UUID uploaderId, String originalKey, String displayKey, String thumbnailKey, String mimeType,
			long sizeBytes) {
		this.uploaderId = uploaderId;
		this.originalKey = originalKey;
		this.displayKey = displayKey;
		this.thumbnailKey = thumbnailKey;
		this.mimeType = mimeType;
		this.sizeBytes = sizeBytes;
	}

	/** Attaches a persisted PENDING image. Flush this change before detaching or deleting it. */
	public void confirm(OwnerType ownerType, UUID ownerId) {
		if (id == null || status != Status.PENDING) {
			throw new IllegalStateException("Only persisted pending images can be confirmed");
		}
		Objects.requireNonNull(ownerType, "ownerType");
		Objects.requireNonNull(ownerId, "ownerId");
		this.ownerType = ownerType;
		this.ownerId = ownerId;
		status = Status.CONFIRMED;
	}

	public void detach(Instant at) {
		if (status != Status.CONFIRMED) {
			throw new IllegalStateException("Only confirmed images can be detached");
		}
		detachedAt = Objects.requireNonNull(at, "at");
		status = Status.DETACHED;
	}

	public void softDelete(Instant at) {
		if (status != Status.CONFIRMED && status != Status.DETACHED) {
			throw new IllegalStateException("Only confirmed or detached images can be soft-deleted");
		}
		deletedAt = Objects.requireNonNull(at, "at");
		status = Status.SOFT_DELETED;
	}

	public UUID getId() {
		return id;
	}

	public UUID getUploaderId() {
		return uploaderId;
	}

	public OwnerType getOwnerType() {
		return ownerType;
	}

	public UUID getOwnerId() {
		return ownerId;
	}

	public Status getStatus() {
		return status;
	}

	public String getOriginalKey() {
		return originalKey;
	}

	public String getDisplayKey() {
		return displayKey;
	}

	public String getThumbnailKey() {
		return thumbnailKey;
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

	public Instant getDetachedAt() {
		return detachedAt;
	}

	public Instant getDeletedAt() {
		return deletedAt;
	}

	public enum OwnerType {
		QUESTION,
		ARTICLE,
		COMMENT
	}

	public enum Status {
		PENDING,
		CONFIRMED,
		DETACHED,
		ORPHANED,
		SOFT_DELETED
	}
}
