package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.moderation.ContentType;

/**
 * Response returned after cascade content removal via {@code POST /api/v1/admin/content-removals} (API-ADM-09).
 */
public record ContentRemovalResponse(ContentType contentType, UUID contentId, String status, Instant deletedAt) {
}
