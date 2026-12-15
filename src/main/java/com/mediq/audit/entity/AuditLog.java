package com.mediq.audit.entity;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Immutable audit log entry mapped to {@code audit_logs} (NFR-07.1..3, BR-29).
 * Database triggers reject {@code UPDATE}, {@code DELETE}, and {@code TRUNCATE} operations.
 */
@Entity
@Table(name = "audit_logs")
public class AuditLog {

	private static final int MAX_ACTION_LENGTH = 100;
	private static final int MAX_TARGET_TYPE_LENGTH = 50;
	private static final int MAX_IP_LENGTH = 45;

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(name = "actor_id")
	private UUID actorId;

	@Column(nullable = false, length = MAX_ACTION_LENGTH)
	private String action;

	@Column(name = "target_type", nullable = false, length = MAX_TARGET_TYPE_LENGTH)
	private String targetType;

	@Column(name = "target_id", nullable = false)
	private UUID targetId;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "jsonb", nullable = false)
	private Map<String, Object> metadata = new LinkedHashMap<>();

	@Column(name = "ip_address", length = MAX_IP_LENGTH)
	private String ipAddress;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected AuditLog() {
	}

	/** Creates an immutable audit log entry with empty metadata and current UTC timestamp. */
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
		this.metadata = metadata == null ? new LinkedHashMap<>() : new LinkedHashMap<>(metadata);
		this.createdAt = Instant.now();
	}

	/**
	 * Creates an immutable audit log entry ready for insertion.
	 *
	 * @param actorId    acting account UUID, or {@code null} for system jobs
	 * @param action     upper-snake-case action code (e.g. {@code SUSPEND})
	 * @param targetType upper-snake-case target entity type (e.g. {@code ACCOUNT})
	 * @param targetId   target entity UUID
	 * @param metadata   non-null JSON object context free of PII or secrets
	 * @param ipAddress  optional caller IP address (stored in DB, never exposed in API DTOs)
	 * @param createdAt  UTC timestamp of the event
	 * @return persisted-ready {@link AuditLog}
	 */
	public static AuditLog record(
		UUID actorId,
		String action,
		String targetType,
		UUID targetId,
		Map<String, Object> metadata,
		String ipAddress,
		Instant createdAt
	) {
		AuditLog entry = new AuditLog();
		entry.actorId = actorId;
		entry.action = action;
		entry.targetType = targetType;
		entry.targetId = targetId;
		entry.metadata = metadata == null ? new LinkedHashMap<>() : new LinkedHashMap<>(metadata);
		entry.ipAddress = ipAddress;
		entry.createdAt = createdAt;
		return entry;
	}

	/** Returns the generated UUID of this audit entry. */
	public UUID getId() {
		return id;
	}

	/** Returns the acting account UUID, or {@code null} for system actions. */
	public UUID getActorId() {
		return actorId;
	}

	/** Returns the upper-snake-case action code. */
	public String getAction() {
		return action;
	}

	/** Returns the upper-snake-case target entity type. */
	public String getTargetType() {
		return targetType;
	}

	/** Returns the target entity UUID. */
	public UUID getTargetId() {
		return targetId;
	}

	/** Returns an unmodifiable view of the JSON metadata object. */
	public Map<String, Object> getMetadata() {
		return metadata == null ? Map.of() : Collections.unmodifiableMap(metadata);
	}

	/** Returns the caller IP address if recorded. */
	public String getIpAddress() {
		return ipAddress;
	}

	/** Returns the UTC creation timestamp. */
	public Instant getCreatedAt() {
		return createdAt;
	}

}
