package com.mediq.moderation;

import java.util.UUID;

import com.mediq.moderation.dto.TagSummary;

/**
 * Admin-only tag catalog service backing {@code /api/v1/admin/tags} (API-ADM-14..15, UC-ADM-012..013).
 */
public interface AdminTagService {

	/**
	 * Creates an immutable specialty tag and records a {@code CREATE_TAG} audit entry in the same transaction
	 * (API-ADM-14, UC-ADM-012).
	 */
	TagSummary createTag(UUID adminId, String name, String ipAddress);

	/**
	 * Soft-deletes an active specialty tag and records a {@code DELETE_TAG} audit entry in the same transaction
	 * (API-ADM-15, UC-ADM-013).
	 */
	void deleteTag(UUID adminId, UUID tagId, String ipAddress);

}
