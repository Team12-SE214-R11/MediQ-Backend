package com.mediq.verification.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;

/** The caller's newest request (API-DV-04). The license number is masked to its last four characters. */
public record OwnVerificationRequest(UUID requestId, VerificationType type, VerificationStatus status,
		String licenseNumberMasked, String specialty, Instant submittedAt, Instant decidedAt, String rejectionReason,
		String revocationReason, Instant licenseFilesPurgeAt, List<LicenseFileView> certificateFiles) {
}
