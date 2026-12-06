package com.mediq.moderation.internal;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.content.ContentModerationService;
import com.mediq.content.ContentModerationService.RootKind;
import com.mediq.moderation.ContentRemovalService;
import com.mediq.moderation.ContentType;
import com.mediq.moderation.dto.ContentRemovalResponse;
import com.mediq.social.CommentModerationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link ContentRemovalService} executing atomic cascade removals and audit logging.
 */
@Service
public class ContentRemovalServiceImpl implements ContentRemovalService {

	private static final String ACTION_CONTENT_REMOVED = "CONTENT_REMOVED";

	private final ContentModerationService contentModerationService;
	private final CommentModerationService commentModerationService;
	private final AuditLogService auditLogService;

	/** Creates the service with content, comment, and audit collaborators. */
	public ContentRemovalServiceImpl(ContentModerationService contentModerationService,
			CommentModerationService commentModerationService, AuditLogService auditLogService) {
		this.contentModerationService = contentModerationService;
		this.commentModerationService = commentModerationService;
		this.auditLogService = auditLogService;
	}

	/**
	 * Removes the target content in one transaction (letting PostgreSQL triggers cascade comments and images) and
	 * records {@code CONTENT_REMOVED} with optional {@code reason} in audit metadata (API-ADM-09, UC-ADM-008).
	 */
	@Override
	@Transactional
	public ContentRemovalResponse removeContent(UUID adminId, ContentType contentType, UUID contentId, String reason,
			String ipAddress) {
		Instant deletedAt = switch (contentType) {
			case QUESTION -> contentModerationService.removeRootContentByAdmin(RootKind.QUESTION, contentId);
			case ARTICLE -> contentModerationService.removeRootContentByAdmin(RootKind.ARTICLE, contentId);
			case COMMENT -> commentModerationService.removeCommentByAdmin(contentId);
		};
		String normalizedReason = (reason == null || reason.isEmpty()) ? null : reason;
		Map<String, Object> metadata = new LinkedHashMap<>();
		metadata.put("reason", normalizedReason);
		auditLogService.record(adminId, ACTION_CONTENT_REMOVED, contentType.name(), contentId, metadata, ipAddress);
		return new ContentRemovalResponse(contentType, contentId, "DELETED", deletedAt);
	}

}
