package com.mediq.audit;

import java.util.List;
import java.util.UUID;

import com.mediq.audit.entity.AuditLog;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only JPA repository for immutable {@link AuditLog} entries (NFR-07.3).
 */
public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

	/**
	 * Loads chronological audit events for a specific target entity (for example report moderation history).
	 *
	 * @param targetType upper-snake-case target type
	 * @param targetId   target entity UUID
	 * @return events ordered oldest-first with deterministic UUID tie-breaking
	 */
	List<AuditLog> findByTargetTypeAndTargetIdOrderByCreatedAtAscIdAsc(String targetType, UUID targetId);

	/** The newest rows of one actor, action and target, newest first: {@code created_at DESC, id DESC}. */
	List<AuditLog> findByActorIdAndActionAndTargetTypeAndTargetIdOrderByCreatedAtDescIdDesc(UUID actorId,
			String action, String targetType, UUID targetId, Limit limit);

}
