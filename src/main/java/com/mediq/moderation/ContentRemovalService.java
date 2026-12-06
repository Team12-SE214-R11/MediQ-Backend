package com.mediq.moderation;

import java.util.UUID;

import com.mediq.moderation.dto.ContentRemovalResponse;

/**
 * Service contract for admin cascade soft-removal of violating content (API-ADM-09, UC-ADM-008).
 */
public interface ContentRemovalService {

	/**
	 * Soft-deletes an {@code ACTIVE} question, article, or comment with {@code ADMIN_REMOVED}, triggering database
	 * cascade deletion of descendant comments and attached images, and records a {@code CONTENT_REMOVED} audit entry.
	 */
	ContentRemovalResponse removeContent(UUID adminId, ContentType contentType, UUID contentId, String reason,
			String ipAddress);

}
