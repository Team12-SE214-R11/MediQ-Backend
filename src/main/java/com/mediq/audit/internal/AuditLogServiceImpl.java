package com.mediq.audit.internal;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditEntry;
import com.mediq.audit.AuditLogRepository;
import com.mediq.audit.AuditLogService;
import com.mediq.audit.entity.AuditLog;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuditLogServiceImpl implements AuditLogService {

	private final AuditLogRepository auditLogRepository;

	AuditLogServiceImpl(AuditLogRepository auditLogRepository) {
		this.auditLogRepository = auditLogRepository;
	}

	/** {@code MANDATORY}: an audit row without the action it describes would be a false record. */
	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(UUID actorId, String action, String targetType, UUID targetId) {
		auditLogRepository.save(new AuditLog(actorId, action, targetType, targetId));
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(UUID actorId, String action, String targetType, UUID targetId, Map<String, Object> metadata) {
		auditLogRepository.save(new AuditLog(actorId, action, targetType, targetId, metadata));
	}

	@Override
	@Transactional(readOnly = true)
	public List<AuditEntry> findRecent(UUID actorId, String action, String targetType, UUID targetId, int limit) {
		return auditLogRepository
			.findByActorIdAndActionAndTargetTypeAndTargetIdOrderByCreatedAtDescIdDesc(actorId, action, targetType,
					targetId, Limit.of(limit))
			.stream()
			.map(row -> new AuditEntry(row.getMetadata(), row.getCreatedAt()))
			.toList();
	}

}
