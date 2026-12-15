package com.mediq.audit.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only audit log entry projection matching OpenAPI {@code AuditLogSummary} (API-ADM-17, UC-ADM-015).
 * Never exposes {@code ip_address} or personal data of deleted accounts (BR-29).
 *
 * @param id            audit entry UUID
 * @param actorId       acting account UUID, or {@code null} for system actions
 * @param actorUsername acting username, or {@code null} for system actions or {@code DELETED} accounts
 * @param action        upper-snake-case action code
 * @param targetType    upper-snake-case target type
 * @param targetId      target entity UUID
 * @param metadata      non-null JSON object context free of PII
 * @param createdAt     UTC timestamp when the action occurred
 */
public record AuditLogSummary(
	UUID id,
	UUID actorId,
	String actorUsername,
	String action,
	String targetType,
	UUID targetId,
	Map<String, Object> metadata,
	Instant createdAt
) {
}
