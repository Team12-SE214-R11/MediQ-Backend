package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.moderation.entity.Report;

/**
 * Chronological status transition item projected from report creation and {@code audit_logs} (API-ADM-03).
 */
public record ReportHistoryEntry(Report.Status status, Instant changedAt, UUID actorId) {
}
