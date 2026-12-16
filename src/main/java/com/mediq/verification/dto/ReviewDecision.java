package com.mediq.verification.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.verification.VerificationStatus;

/** Result of approve, reject and revoke. */
public record ReviewDecision(UUID requestId, VerificationStatus status, Role applicantRole, UUID reviewerId,
		Instant decidedAt, String reason, UUID cancelledRequestId, String message) {
}
