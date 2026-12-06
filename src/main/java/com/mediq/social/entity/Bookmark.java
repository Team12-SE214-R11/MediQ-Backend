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

@Entity
@Table(name = "bookmarks")
public class Bookmark {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "account_id", nullable = false, updatable = false)
	private UUID accountId;

	@Enumerated(EnumType.STRING)
	@Column(name = "target_type", nullable = false, updatable = false, length = 50)
	private TargetType targetType;

	@Column(name = "target_id", nullable = false, updatable = false)
	private UUID targetId;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	protected Bookmark() {
	}

	public Bookmark(UUID accountId, TargetType targetType, UUID targetId) {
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

	public Instant getCreatedAt() {
		return createdAt;
	}

	public enum TargetType {
		QUESTION,
		ARTICLE
	}
}
