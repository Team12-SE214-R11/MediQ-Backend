package com.mediq.moderation.entity;

import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.ReportChangedEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import org.springframework.data.domain.DomainEvents;

/**
 * Maps {@code reports}. Only what the account-deletion flow needs is exposed for now; the moderation module adds its
 * own behaviour (create, review, resolve) on top of this mapping.
 */
@Entity
@Table(name = "reports")
public class Report {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "reporter_id", nullable = false, updatable = false)
	private UUID reporterId;

	@Column(name = "handled_by")
	private UUID handledBy;

	@Enumerated(EnumType.STRING)
	@Column(name = "target_type", nullable = false, updatable = false, length = 20)
	private TargetType targetType;

	@Column(name = "target_id", nullable = false, updatable = false)
	private UUID targetId;

	@Column(name = "reason", nullable = false, updatable = false, length = 1000)
	private String reason;

	@Generated
	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private Status status;

	@Column(name = "resolution_note", length = 1000)
	private String resolutionNote;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "reviewed_at")
	private Instant reviewedAt;

	@Generated(event = EventType.UPDATE)
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	protected Report() {
	}

	public Report(UUID reporterId, TargetType targetType, UUID targetId, String reason) {
		this.reporterId = reporterId;
		this.targetType = targetType;
		this.targetId = targetId;
		this.reason = reason;
	}

	/** Spring Data publishes after save, when PostgreSQL has assigned the report id and initial status. */
	@DomainEvents
	List<ReportChangedEvent> creationEvents() {
		if (status != Status.PENDING) {
			return List.of();
		}
		return List.of(new ReportChangedEvent(ReportChangedEvent.Change.CREATED, id, null, null, reporterId, null,
				NotificationRelatedType.valueOf(targetType.name()), targetId));
	}

	/** Transitions from {@code PENDING} to {@code REVIEWING} (API-ADM-04, UC-ADM-003). */
	public void startReview(UUID adminId, Instant now) {
		this.status = Status.REVIEWING;
		this.handledBy = adminId;
		this.reviewedAt = now;
	}

	/** Transitions from {@code REVIEWING} to {@code RESOLVED} (API-ADM-05, UC-ADM-004). */
	public void resolve(UUID adminId, Instant now) {
		this.status = Status.RESOLVED;
		this.handledBy = adminId;
		this.reviewedAt = now;
	}

	/** Transitions from {@code REVIEWING} to {@code REJECTED} (API-ADM-06, UC-ADM-005). */
	public void reject(UUID adminId, Instant now) {
		this.status = Status.REJECTED;
		this.handledBy = adminId;
		this.reviewedAt = now;
	}

	/** Transitions from {@code REJECTED} back to {@code REVIEWING} (API-ADM-07, UC-ADM-006). */
	public void reopen(UUID adminId, Instant now) {
		this.status = Status.REVIEWING;
		this.handledBy = adminId;
		this.reviewedAt = now;
	}

	public UUID getId() {
		return id;
	}

	public UUID getReporterId() {
		return reporterId;
	}

	public UUID getHandledBy() {
		return handledBy;
	}

	public TargetType getTargetType() {
		return targetType;
	}

	public UUID getTargetId() {
		return targetId;
	}

	public String getReason() {
		return reason;
	}

	public Status getStatus() {
		return status;
	}

	public String getResolutionNote() {
		return resolutionNote;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getReviewedAt() {
		return reviewedAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public enum TargetType {
		QUESTION,
		ARTICLE,
		COMMENT,
		ACCOUNT
	}

	public enum Status {
		PENDING,
		REVIEWING,
		RESOLVED,
		REJECTED
	}
}
