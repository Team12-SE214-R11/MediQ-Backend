package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.moderation.entity.Report;

/**
 * Moderation queue summary returned by {@code GET /api/v1/admin/reports} (API-ADM-02, UC-ADM-002).
 */
public record ReportSummary(UUID id, Report.TargetType targetType, UUID targetId, String targetExcerpt, String reason,
		AuthorSummary reporter, Instant createdAt, Report.Status status) {
}
