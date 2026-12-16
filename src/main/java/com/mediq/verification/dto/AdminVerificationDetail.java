package com.mediq.verification.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;

/** Everything an Admin needs to decide (API-DV-07). */
public record AdminVerificationDetail(UUID requestId, VerificationType type, VerificationStatus status,
		String licenseNumberMasked, String specialty, Instant submittedAt, Instant decidedAt, String rejectionReason,
		String revocationReason, Instant licenseFilesPurgeAt, AdminApplicant applicant, String licenseNumber,
		String professionalTitle, String workplace, Short practiceStartYear, Instant consentedAt,
		String consentVersion, AuthorSummary reviewer, List<LicenseFileView> certificateFiles) {
}
