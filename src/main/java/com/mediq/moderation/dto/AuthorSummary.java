package com.mediq.moderation.dto;

import java.util.UUID;

/**
 * Public author summary embedded in moderation report payloads (OpenAPI {@code AuthorSummary}).
 */
public record AuthorSummary(UUID id, String username, String displayName, String avatarUrl, boolean verifiedDoctor) {
}
