package com.mediq.content.entity;

import java.time.Instant;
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
 * Medical question entity mapped to {@code questions} (CLASS-03).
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

	@Column(name = "title", nullable = false, length = 300)
	private String title;

	@Column(name = "body", nullable = false, columnDefinition = "text")
	private String body;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 10)
	private Status status = Status.ACTIVE;

	@Enumerated(EnumType.STRING)
	@Column(name = "delete_reason", length = 24)
	private DeleteReason deleteReason;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	protected Question() {
	}

	/** Creates a new active question. */
	public Question(UUID authorId, String title, String body) {
		this.authorId = authorId;
		this.title = title;
		this.body = body;
	}

	/** Soft-deletes the question on admin removal; DB triggers cascade to comments and images. */
	public void softDeleteByAdmin(Instant now) {
		if (status == Status.DELETED) {
			return;
		}
		this.status = Status.DELETED;
		this.deletedAt = now;
		this.deleteReason = DeleteReason.ADMIN_REMOVED;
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

	public Status getStatus() {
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

	/** Lifecycle status of a question. */
	public enum Status {
		ACTIVE,
		DELETED
	}

	/** Soft-delete reason matching {@code chk_questions_deleted}. */
	public enum DeleteReason {
		USER_DELETED,
		ADMIN_REMOVED
	}

}
