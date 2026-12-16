package com.mediq.verification.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.verification.VerificationStatus;

/** Result of reopen (API-DV-12). */
public record ReopenResult(UUID requestId, VerificationStatus status, Instant reopenedAt, UUID reviewerId,
		String message) {
}
