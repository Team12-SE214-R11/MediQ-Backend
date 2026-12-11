package com.mediq.verification.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;

/** Response of API-DV-01..03. */
public record SubmissionResult(UUID requestId, VerificationType type, VerificationStatus status, Instant submittedAt,
		Instant consentedAt, String consentVersion, String message) {
}
