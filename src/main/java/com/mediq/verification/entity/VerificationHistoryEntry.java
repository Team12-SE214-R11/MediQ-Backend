package com.mediq.verification.entity;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.mediq.verification.HistoryAction;
import com.mediq.verification.VerificationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.springframework.data.domain.DomainEvents;

/** One append-only event of a verification request ({@code verification_history_entries}); no mutators (BR-29). */
@Entity
@Table(name = "verification_history_entries")
public class VerificationHistoryEntry {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "verification_id", nullable = false, updatable = false)
	private UUID verificationId;

	/** The account that acted; null for the system. */
	@Column(name = "actor_id", updatable = false)
	private UUID actorId;

	@Enumerated(EnumType.STRING)
	@Column(name = "action", nullable = false, updatable = false, length = 20)
	private HistoryAction action;

	@Enumerated(EnumType.STRING)
	@Column(name = "from_status", updatable = false, length = 20)
	private VerificationStatus fromStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "to_status", nullable = false, updatable = false, length = 20)
	private VerificationStatus toStatus;

	@Column(name = "reason", updatable = false, length = 1000)
	private String reason;

	@Generated
	@Column(name = "occurred_at", nullable = false, insertable = false, updatable = false)
	private Instant occurredAt;

	protected VerificationHistoryEntry() {
	}

	public VerificationHistoryEntry(UUID verificationId, UUID actorId, HistoryAction action,
			VerificationStatus fromStatus, VerificationStatus toStatus, String reason) {
		this.verificationId = Objects.requireNonNull(verificationId, "verificationId");
		this.actorId = actorId;
		this.action = Objects.requireNonNull(action, "action");
		this.fromStatus = fromStatus;
		this.toStatus = Objects.requireNonNull(toStatus, "toStatus");
		this.reason = reason;
	}

	/** The history id identifies one decision, even after an admin reopens and rejects the same request. */
	@DomainEvents
	List<DecisionRecorded> decisionEvents() {
		return switch (action) {
			case APPROVED, REJECTED, REVOKED -> List.of(new DecisionRecorded(id));
			case SUBMITTED, CANCELLED, REOPENED -> List.of();
		};
	}

	public record DecisionRecorded(UUID historyId) {
	}

	public UUID getId() {
		return id;
	}

	public UUID getVerificationId() {
		return verificationId;
	}

	public UUID getActorId() {
		return actorId;
	}

	public HistoryAction getAction() {
		return action;
	}

	public VerificationStatus getFromStatus() {
		return fromStatus;
	}

	public VerificationStatus getToStatus() {
		return toStatus;
	}

	public String getReason() {
		return reason;
	}

	public Instant getOccurredAt() {
		return occurredAt;
	}

}
