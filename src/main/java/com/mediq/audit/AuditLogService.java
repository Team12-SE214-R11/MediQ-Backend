package com.mediq.audit;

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

}
