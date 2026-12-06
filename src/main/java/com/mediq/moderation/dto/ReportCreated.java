package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.moderation.entity.Report;

/**
 * Response returned after submitting a report via {@code POST /api/v1/reports} (API-ADM-01).
 */
public record ReportCreated(UUID id, Report.TargetType targetType, UUID targetId, String reason, Report.Status status,
		Instant createdAt) {
}
