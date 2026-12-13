package com.mediq.audit;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;

/**
 * Public service contract for recording and querying immutable {@code audit_logs} entries (NFR-07.1..3, BR-29).
 */
public interface AuditLogService {

	/**
	 * Appends a new immutable audit log entry inside the active transaction.
	 *
	 * @param actorId    acting account UUID, or {@code null} for system jobs
	 * @param action     upper-snake-case action code
	 * @param targetType upper-snake-case target entity type
	 * @param targetId   target entity UUID
	 * @param metadata   context attributes (sanitized to strip any PII/secret keys)
	 * @param ipAddress  optional caller IP address
	 * @return persisted audit entry UUID
	 */
	UUID record(UUID actorId, String action, String targetType, UUID targetId, Map<String, Object> metadata,
			String ipAddress);

	/**
	 * Appends an audit log entry without extra metadata or IP address.
	 *
	 * @param actorId    acting account UUID, or {@code null} for system jobs
	 * @param action     upper-snake-case action code
	 * @param targetType upper-snake-case target entity type
	 * @param targetId   target entity UUID
	 */
	default void record(UUID actorId, String action, String targetType, UUID targetId) {
		record(actorId, action, targetType, targetId, null, null);
	}

	/**
	 * Returns an offset-paged list of audit log entries ordered newest-first (API-ADM-17, UC-ADM-015).
	 *
	 * @param query validated 1-based pagination parameters ({@code size <= 20})
	 * @return paginated {@link AuditLogSummary} response
	 */
	PaginationResponse<AuditLogSummary> listAuditLogs(PageQuery query);

	/**
	 * Returns chronological audit events for a specific target entity.
	 *
	 * @param targetType upper-snake-case target type
	 * @param targetId   target entity UUID
	 * @return events ordered oldest-first
	 */
	List<AuditLogSummary> findTargetHistory(String targetType, UUID targetId);

	/**
	 * Records one action with its context. Same rules as {@link #record(UUID, String, String, UUID)}.
	 *
	 * @param metadata internal ids, versions and timestamps that explain the action; no personal data (BR-23)
	 */
	default void record(UUID actorId, String action, String targetType, UUID targetId, Map<String, Object> metadata) {
		record(actorId, action, targetType, targetId, metadata, null);
	}

	/**
	 * The newest rows an actor wrote for one action on one target, newest first, at most {@code limit}.
	 *
	 * @return the rows with their metadata; empty when there are none
	 */
	List<AuditEntry> findRecent(UUID actorId, String action, String targetType, UUID targetId, int limit);

}
