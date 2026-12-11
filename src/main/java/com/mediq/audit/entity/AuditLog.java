package com.mediq.audit.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One append-only row of {@code audit_logs} (NFR-07.3, BR-29). The database rejects UPDATE and DELETE, so every
 * column is write-once and there are no mutators. Only internal ids are stored, never personal data (BR-23).
 */
@Entity
@Table(name = "audit_logs")
public class AuditLog {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "actor_id", updatable = false)
	private UUID actorId;

	@Column(name = "action", nullable = false, updatable = false, length = 100)
	private String action;

	@Column(name = "target_type", nullable = false, updatable = false, length = 50)
	private String targetType;

	@Column(name = "target_id", nullable = false, updatable = false)
	private UUID targetId;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "metadata", nullable = false, updatable = false)
	private Map<String, Object> metadata = new HashMap<>();

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	protected AuditLog() {
	}

	/**
	 * @param actorId the account that acted, or null for a system job
	 * @param action UPPER_SNAKE_CASE, for example {@code ACCOUNT_SELF_DELETED}
	 * @param targetType UPPER_SNAKE_CASE, for example {@code ACCOUNT}
	 */
	public AuditLog(UUID actorId, String action, String targetType, UUID targetId) {
		this(actorId, action, targetType, targetId, Map.of());
	}

	/**
	 * @param metadata context of the action; internal ids, versions and timestamps only, never personal data (BR-23)
	 */
	public AuditLog(UUID actorId, String action, String targetType, UUID targetId, Map<String, Object> metadata) {
		this.actorId = actorId;
		this.action = action;
		this.targetType = targetType;
		this.targetId = targetId;
		this.metadata = new HashMap<>(metadata);
	}

	public UUID getId() {
		return id;
	}

	public UUID getActorId() {
		return actorId;
	}

	public String getAction() {
		return action;
	}

	public String getTargetType() {
		return targetType;
	}

	public UUID getTargetId() {
		return targetId;
	}

	public Map<String, Object> getMetadata() {
		return metadata;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
