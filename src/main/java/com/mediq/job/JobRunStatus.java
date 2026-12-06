package com.mediq.job;

/**
 * Execution lifecycle states enforced by {@code chk_job_runs_status} in PostgreSQL.
 */
public enum JobRunStatus {

	RUNNING,
	SUCCESS,
	FAILED,
	SKIPPED

}
