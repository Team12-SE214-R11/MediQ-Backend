package com.mediq.moderation.internal;

import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.content.TagAlreadyExistsException;
import com.mediq.content.TagService;
import com.mediq.content.TagService.TagView;
import com.mediq.moderation.AdminTagService;
import com.mediq.moderation.ModerationErrorCode;
import com.mediq.moderation.dto.TagSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link AdminTagService} coordinating {@link TagService} and {@link AuditLogService}
 * within a single database transaction.
 */
@Service
public class AdminTagServiceImpl implements AdminTagService {

	private static final String TARGET_TYPE_TAG = "TAG";
	private static final String ACTION_CREATE_TAG = "CREATE_TAG";
	private static final String ACTION_DELETE_TAG = "DELETE_TAG";

	private final TagService tagService;
	private final AuditLogService auditLogService;

	/** Creates the service with tag catalog and audit log collaborators. */
	public AdminTagServiceImpl(TagService tagService, AuditLogService auditLogService) {
		this.tagService = tagService;
		this.auditLogService = auditLogService;
	}

	/**
	 * Creates a tag, translates duplicate active names to 409 {@code TAG_ALREADY_EXISTS}, and records a
	 * {@code CREATE_TAG} audit entry in the same transaction (UC-ADM-012, BR-17, NFR-07.1).
	 */
	@Override
	@Transactional
	public TagSummary createTag(UUID adminId, String name, String ipAddress) {
		TagView created;
		try {
			created = tagService.createTag(name);
		}
		catch (TagAlreadyExistsException ex) {
			throw new AppException(ModerationErrorCode.TAG_ALREADY_EXISTS);
		}
		auditLogService.record(adminId, ACTION_CREATE_TAG, TARGET_TYPE_TAG, created.id(),
				Map.of("name", created.name()), ipAddress);
		return new TagSummary(created.id(), created.name());
	}

	/**
	 * Soft-deletes an active tag and records a {@code DELETE_TAG} audit entry in the same transaction (UC-ADM-013,
	 * NFR-07.1).
	 */
	@Override
	@Transactional
	public void deleteTag(UUID adminId, UUID tagId, String ipAddress) {
		tagService.deleteTag(tagId);
		auditLogService.record(adminId, ACTION_DELETE_TAG, TARGET_TYPE_TAG, tagId, null, ipAddress);
	}

}
