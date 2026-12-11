package com.mediq.verification.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.verification.HistoryAction;
import com.mediq.verification.VerificationStatus;

/** One event of API-DV-05. {@code reviewer} is null for SUBMITTED and CANCELLED. */
public record VerificationHistoryItem(UUID id, UUID requestId, HistoryAction action, VerificationStatus fromStatus,
		VerificationStatus toStatus, Instant occurredAt, AuthorSummary reviewer, String reason) {
}
