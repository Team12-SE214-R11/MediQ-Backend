package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.moderation.entity.Report;

/**
 * Response returned by report workflow transitions ({@code review}, {@code resolve}, {@code reject}, {@code reopen}).
 */
public record ReportTransitionResponse(UUID id, Report.Status status, Instant updatedAt) {
}
