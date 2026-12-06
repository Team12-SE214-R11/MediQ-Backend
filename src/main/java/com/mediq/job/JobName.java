package com.mediq.job;

/**
 * Canonical scheduled job names enforced by {@code chk_job_runs_job_name} in PostgreSQL (DB-05 §4.1).
 * Each enum constant also serves as the ShedLock distributed lock name.
 */
public enum JobName {

	ORPHAN_IMAGE_CLEANUP,
	LICENSE_FILE_PURGE,
	ACCOUNT_AUTO_UNSUSPEND,
	EMAIL_OUTBOX_RETRY

}
