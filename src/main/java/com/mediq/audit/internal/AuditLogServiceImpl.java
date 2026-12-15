package com.mediq.audit.internal;

import java.time.Clock;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.mediq.audit.AuditActorLookup;
import com.mediq.audit.AuditEntry;
import com.mediq.audit.AuditLogRepository;
import com.mediq.audit.AuditLogService;
import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.audit.entity.AuditLog;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link AuditLogService} handling PII-safe metadata sanitization, append-only persistence,
 * and DTO projection for {@code GET /admin/audit-logs}.
 */
@Service
public class AuditLogServiceImpl implements AuditLogService {

	private static final Pattern UPPER_SNAKE_CASE = Pattern.compile("^[A-Z][A-Z0-9_]*$");

	private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt")
		.and(Sort.by(Sort.Direction.DESC, "id"));

	private static final Set<String> FORBIDDEN_METADATA_KEYS = Set.of("email", "password", "passwordhash",
			"password_hash", "token", "accesstoken", "refreshtoken", "totpsecret", "totp_secret", "ipaddress",
			"ip_address", "username", "displayname", "display_name");

	private final AuditLogRepository auditLogRepository;

	private final AuditActorLookup auditActorLookup;

	private final Clock clock;

	/** Creates an audit log service backed by JPA, actor lookup, and UTC clock. */
	public AuditLogServiceImpl(AuditLogRepository auditLogRepository, AuditActorLookup auditActorLookup, Clock clock) {
		this.auditLogRepository = auditLogRepository;
		this.auditActorLookup = auditActorLookup;
		this.clock = clock;
	}

	/** Validates formatting constraints, strips sensitive keys from metadata, and inserts an immutable audit row. */
	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID record(UUID actorId, String action, String targetType, UUID targetId, Map<String, Object> metadata,
			String ipAddress) {
		String normalizedAction = requireUpperSnakeCase(action, "action");
		String normalizedTargetType = requireUpperSnakeCase(targetType, "targetType");
		Objects.requireNonNull(targetId, "targetId must not be null");

		AuditLog entry = AuditLog.record(actorId, normalizedAction, normalizedTargetType, targetId,
				sanitizeMetadata(metadata), ipAddress, clock.instant());
		return auditLogRepository.saveAndFlush(entry).getId();
	}

	/** Reads an offset page of audit logs ordered newest-first without recording a read audit entry. */
	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<AuditLogSummary> listAuditLogs(PageQuery query) {
		Page<AuditLog> page = auditLogRepository.findAll(query.toPageable(NEWEST_FIRST));
		Map<UUID, String> usernames = resolveActorUsernames(page.getContent());
		return PaginationResponse.from(page, entry -> toSummary(entry, usernames));
	}

	/** Returns chronological audit entries for a single target entity. */
	@Override
	@Transactional(readOnly = true)
	public List<AuditLogSummary> findTargetHistory(String targetType, UUID targetId) {
		String normalizedTargetType = requireUpperSnakeCase(targetType, "targetType");
		Objects.requireNonNull(targetId, "targetId must not be null");

		List<AuditLog> entries = auditLogRepository
			.findByTargetTypeAndTargetIdOrderByCreatedAtAscIdAsc(normalizedTargetType, targetId);
		Map<UUID, String> usernames = resolveActorUsernames(entries);
		return entries.stream().map(entry -> toSummary(entry, usernames)).toList();
	}

	private Map<UUID, String> resolveActorUsernames(Collection<AuditLog> entries) {
		List<UUID> actorIds = entries.stream().map(AuditLog::getActorId).filter(Objects::nonNull).distinct().toList();
		if (actorIds.isEmpty()) {
			return Map.of();
		}
		return auditActorLookup.findActiveUsernamesByIds(actorIds);
	}

	private static AuditLogSummary toSummary(AuditLog entry, Map<UUID, String> usernames) {
		String actorUsername = entry.getActorId() == null ? null : usernames.get(entry.getActorId());
		return new AuditLogSummary(entry.getId(), entry.getActorId(), actorUsername, entry.getAction(),
				entry.getTargetType(), entry.getTargetId(), sanitizeMetadata(entry.getMetadata()),
				entry.getCreatedAt());
	}

	private static String requireUpperSnakeCase(String value, String fieldName) {
		if (value == null || !UPPER_SNAKE_CASE.matcher(value).matches()) {
			throw new IllegalArgumentException(fieldName + " must match ^[A-Z][A-Z0-9_]*$");
		}
		return value;
	}

	private static Map<String, Object> sanitizeMetadata(Map<String, Object> raw) {
		if (raw == null || raw.isEmpty()) {
			return Map.of();
		}
		Map<String, Object> sanitized = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : raw.entrySet()) {
			String key = entry.getKey();
			if (key != null && !FORBIDDEN_METADATA_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
				sanitized.put(key, entry.getValue());
			}
		}
		return Collections.unmodifiableMap(sanitized);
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
