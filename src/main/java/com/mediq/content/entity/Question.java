package com.mediq.content.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

/**
 * A medical question ({@code questions}). The text is changed only through
 * {@code QuestionRepository.saveText}, so the {@code updated_at} trigger fires even when just tags or images changed.
 */
@Entity
@Table(name = "questions")
public class Question {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "author_id", nullable = false, updatable = false)
	private UUID authorId;

	@Column(name = "title", nullable = false, updatable = false, length = 300)
	private String title;

	@Column(name = "body", nullable = false, updatable = false, length = 10000)
	private String body;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 10)
	private ContentStatus status = ContentStatus.ACTIVE;

	@Enumerated(EnumType.STRING)
	@Column(name = "delete_reason", length = 24)
	private DeleteReason deleteReason;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	protected Question() {
	}

	public Question(UUID authorId, String title, String body) {
		this.authorId = Objects.requireNonNull(authorId, "authorId");
		this.title = Objects.requireNonNull(title, "title");
		this.body = Objects.requireNonNull(body, "body");
	}

	/** Soft delete (BR-11). The database trigger cascades to comments and images in the same statement. */
	public void markDeleted(Instant at, DeleteReason reason) {
		if (status != ContentStatus.ACTIVE) {
			throw new IllegalStateException("Only an active question can be deleted");
		}
		this.status = ContentStatus.DELETED;
		this.deletedAt = Objects.requireNonNull(at, "at");
		this.deleteReason = Objects.requireNonNull(reason, "reason");
	}

	public UUID getId() {
		return id;
	}

	public UUID getAuthorId() {
		return authorId;
	}

	public String getTitle() {
		return title;
	}

	public String getBody() {
		return body;
	}

	public ContentStatus getStatus() {
		return status;
	}

	public DeleteReason getDeleteReason() {
		return deleteReason;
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
