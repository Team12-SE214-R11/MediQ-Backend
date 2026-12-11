package com.mediq.audit;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Writes the append-only audit trail (BR-29). Call it inside the transaction of the action it records, so the audit
 * row and the action commit or roll back together.
 */
public interface AuditLogService {

	/**
	 * Records one action.
	 *
	 * @param actorId the account that acted, or null for a system job
	 * @param action UPPER_SNAKE_CASE name of the action
	 * @param targetType UPPER_SNAKE_CASE kind of the target, for example {@code ACCOUNT}
	 * @param targetId internal id of the target; never put personal data in the audit trail (BR-23)
	 */
	void record(UUID actorId, String action, String targetType, UUID targetId);

	/**
	 * Records one action with its context. Same rules as {@link #record(UUID, String, String, UUID)}.
	 *
	 * @param metadata internal ids, versions and timestamps that explain the action; no personal data (BR-23)
	 */
	void record(UUID actorId, String action, String targetType, UUID targetId, Map<String, Object> metadata);

	/**
	 * The newest rows an actor wrote for one action on one target, newest first, at most {@code limit}.
	 *
	 * @return the rows with their metadata; empty when there are none
	 */
	List<AuditEntry> findRecent(UUID actorId, String action, String targetType, UUID targetId, int limit);

}
