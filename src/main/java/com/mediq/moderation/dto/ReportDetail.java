package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.moderation.entity.Report;

/**
 * Full administrative report detail returned by {@code GET /api/v1/admin/reports/{reportId}} (API-ADM-03).
 */
public record ReportDetail(UUID id, Report.TargetType targetType, UUID targetId, String targetExcerpt, String reason,
		AuthorSummary reporter, Instant createdAt, Report.Status status, Instant updatedAt,
		List<ReportHistoryEntry> history, ReportTargetDetail target) {
}
