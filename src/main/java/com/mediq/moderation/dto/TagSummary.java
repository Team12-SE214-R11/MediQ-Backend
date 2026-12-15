package com.mediq.moderation.dto;

import java.util.UUID;

/**
 * Tag summary returned by {@code POST /api/v1/admin/tags} (API-ADM-14, UC-ADM-012).
 */
public record TagSummary(UUID id, String name) {
}
