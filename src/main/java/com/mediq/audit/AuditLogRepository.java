package com.mediq.audit;

import java.util.List;
import java.util.UUID;

import com.mediq.audit.entity.AuditLog;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

	/** The newest rows of one actor, action and target, newest first: {@code created_at DESC, id DESC}. */
	List<AuditLog> findByActorIdAndActionAndTargetTypeAndTargetIdOrderByCreatedAtDescIdDesc(UUID actorId,
			String action, String targetType, UUID targetId, Limit limit);
}
