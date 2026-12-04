package com.mediq.social.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

@Entity
@Table(name = "votes")
public class Vote {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "account_id", updatable = false)
	private UUID accountId;

	@Enumerated(EnumType.STRING)
	@Column(name = "target_type", nullable = false, updatable = false, length = 50)
	private TargetType targetType;

	@Column(name = "target_id", nullable = false, updatable = false)
	private UUID targetId;

	@Enumerated(EnumType.STRING)
	@Column(name = "state", nullable = false, length = 8)
	private State state = State.NONE;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = EventType.UPDATE)
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	protected Vote() {
	}

	public Vote(UUID accountId, TargetType targetType, UUID targetId) {
		this.accountId = accountId;
		this.targetType = targetType;
		this.targetId = targetId;
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public TargetType getTargetType() {
		return targetType;
	}

	public UUID getTargetId() {
		return targetId;
	}

	public State getState() {
		return state;
	}

	public void setState(State state) {
		this.state = state;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public enum TargetType {
		ARTICLE,
		COMMENT
	}

	public enum State {
		UPVOTE,
		DOWNVOTE,
		NONE
	}
}
