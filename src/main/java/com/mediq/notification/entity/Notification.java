package com.mediq.notification.entity;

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
@Table(name = "notifications")
public class Notification {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "recipient_id", nullable = false)
	private UUID recipientId;

	@Column(name = "actor_id")
	private UUID actorId;

	@Column(name = "event_id", nullable = false)
	private UUID eventId;

	@Enumerated(EnumType.STRING)
	@Column(name = "type", nullable = false, length = 32)
	private Type type;

	@Column(name = "title", nullable = false, length = 200)
	private String title;

	@Column(name = "summary", nullable = false, length = 500)
	private String summary;

	@Enumerated(EnumType.STRING)
	@Column(name = "related_type", length = 50)
	private RelatedType relatedType;

	@Column(name = "related_id")
	private UUID relatedId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 6)
	private Status status = Status.UNREAD;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "read_at")
	private Instant readAt;

	protected Notification() {
	}

	public Notification(UUID recipientId, UUID actorId, UUID eventId, Type type, String title, String summary,
			RelatedType relatedType, UUID relatedId) {
		this.recipientId = recipientId;
		this.actorId = actorId;
		this.eventId = eventId;
		this.type = type;
		this.title = title;
		this.summary = summary;
		this.relatedType = relatedType;
		this.relatedId = relatedId;
	}

	public void markRead(Instant at) {
		if (id == null) {
			throw new IllegalStateException("Persist the notification before marking it read");
		}
		if (status == Status.READ) {
			return;
		}
		readAt = Objects.requireNonNull(at, "at");
		status = Status.READ;
	}

	public UUID getId() {
		return id;
	}

	public UUID getRecipientId() {
		return recipientId;
	}

	public UUID getActorId() {
		return actorId;
	}

	public UUID getEventId() {
		return eventId;
	}

	public Type getType() {
		return type;
	}

	public String getTitle() {
		return title;
	}

	public String getSummary() {
		return summary;
	}

	public RelatedType getRelatedType() {
		return relatedType;
	}

	public UUID getRelatedId() {
		return relatedId;
	}

	public Status getStatus() {
		return status;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getReadAt() {
		return readAt;
	}

	public enum Type {
		COMMENT_ON_QUESTION,
		COMMENT_ON_ARTICLE,
		REPLY_TO_COMMENT,
		VERIFICATION_APPROVED,
		VERIFICATION_REJECTED,
		VERIFICATION_REVOKED,
		REPORT_CREATED,
		REPORT_RESOLVED,
		REPORT_REJECTED,
		REPORT_REOPENED,
		REPORT_AGAINST_YOU_RESOLVED
	}

	public enum RelatedType {
		QUESTION,
		ARTICLE,
		COMMENT,
		DOCTOR_VERIFICATION,
		ACCOUNT
	}

	public enum Status {
		UNREAD,
		READ
	}
}
