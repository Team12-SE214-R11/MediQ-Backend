package com.mediq.verification;

/** Matches {@code chk_doctor_verifications_status}. CANCELLED is set by the system only (revoke, account deletion). */
public enum VerificationStatus {
	PENDING,
	APPROVED,
	REJECTED,
	REVOKED,
	CANCELLED
}
