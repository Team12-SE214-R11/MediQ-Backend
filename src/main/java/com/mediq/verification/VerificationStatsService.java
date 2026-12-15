package com.mediq.verification;

/**
 * Public service contract of the {@code verification} module exposing dashboard counts.
 */
public interface VerificationStatsService {

	/** Counts doctor verification requests currently in {@code PENDING} status (API-ADM-16). */
	long countPendingVerifications();

}
