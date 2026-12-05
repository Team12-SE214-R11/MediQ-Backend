package com.mediq.social.entity;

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
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

@Entity
@Table(name = "comments")
// The updated_at trigger fires whenever a SQL UPDATE includes the content column.
@DynamicUpdate
public class Comment {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "author_id", nullable = false, updatable = false)
	private UUID authorId;

	@Column(name = "question_id", updatable = false)
	private UUID questionId;

	@Column(name = "article_id", updatable = false)
	private UUID articleId;

	@Column(name = "parent_comment_id", updatable = false)
	private UUID parentCommentId;

	// PostgreSQL derives both root fields from the foreign keys when the row is inserted.
	@Generated
	@Enumerated(EnumType.STRING)
	@Column(name = "root_type", nullable = false, insertable = false, updatable = false, length = 50)
	private RootType rootType;

	@Generated
	@Column(name = "root_id", nullable = false, insertable = false, updatable = false)
	private UUID rootId;

	@Column(name = "content", nullable = false, length = 2000)
	private String content;

	@Column(name = "score", nullable = false)
	private int score;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 10)
	private Status status = Status.ACTIVE;

	@Enumerated(EnumType.STRING)
	@Column(name = "delete_reason", length = 24)
	private DeleteReason deleteReason;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = EventType.UPDATE)
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	protected Comment() {
	}

	private Comment(UUID authorId, UUID questionId, UUID articleId, UUID parentCommentId, String content) {
		this.authorId = Objects.requireNonNull(authorId, "authorId");
		this.questionId = questionId;
		this.articleId = articleId;
		this.parentCommentId = parentCommentId;
		this.content = Objects.requireNonNull(content, "content");
	}

	public static Comment onQuestion(UUID authorId, UUID questionId, UUID parentCommentId, String content) {
		return new Comment(authorId, Objects.requireNonNull(questionId, "questionId"), null, parentCommentId, content);
	}

	public static Comment onArticle(UUID authorId, UUID articleId, UUID parentCommentId, String content) {
		return new Comment(authorId, null, Objects.requireNonNull(articleId, "articleId"), parentCommentId, content);
	}

	/** Soft-deletes this comment and lets the database assign cascade reasons to affected rows. */
	public void softDelete(DeleteReason reason, Instant at) {
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(at, "at");
		if (reason != DeleteReason.USER_DELETED && reason != DeleteReason.ADMIN_REMOVED) {
			throw new IllegalArgumentException("Cascade delete reasons are assigned by the database");
		}
		if (id == null) {
			throw new IllegalStateException("Persist the comment before soft-deleting it");
		}
		if (status == Status.DELETED) {
			return;
		}
		deleteReason = reason;
		deletedAt = at;
		status = Status.DELETED;
	}

	public UUID getId() {
		return id;
	}

	public UUID getAuthorId() {
		return authorId;
	}

	public UUID getQuestionId() {
		return questionId;
	}

	public UUID getArticleId() {
		return articleId;
	}

	public UUID getParentCommentId() {
		return parentCommentId;
	}

	public RootType getRootType() {
		return rootType;
	}

	public UUID getRootId() {
		return rootId;
	}

	public String getContent() {
		return content;
	}

	public void setContent(String content) {
		if (status == Status.DELETED) {
			throw new IllegalStateException("A deleted comment cannot be edited");
		}
		this.content = Objects.requireNonNull(content, "content");
	}

	/** Read-only: change the score with {@code CommentRepository.incrementScore} so concurrent votes are not lost. */
	public int getScore() {
		return score;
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

	public enum RootType {
		QUESTION,
		ARTICLE
	}

	public enum Status {
		ACTIVE,
		DELETED
	}

	public enum DeleteReason {
		USER_DELETED,
		ADMIN_REMOVED,
		CASCADE_FROM_ROOT,
		CASCADE_FROM_PARENT
	}
}
