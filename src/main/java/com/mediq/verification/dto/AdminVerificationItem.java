package com.mediq.verification.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;

/** One row of the review queue (API-DV-06): the licence number is masked and there is no evidence URL. */
public record AdminVerificationItem(UUID requestId, VerificationType type, VerificationStatus status,
		String licenseNumberMasked, String specialty, Instant submittedAt, Instant decidedAt, String rejectionReason,
		String revocationReason, Instant licenseFilesPurgeAt, AuthorSummary applicant) {
}
