package com.mediq.job.entity;

import java.time.Instant;
import java.util.UUID;

import com.mediq.job.JobName;
import com.mediq.job.JobRunStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Execution history row mapped to {@code job_runs} (DB-05 §4.2, ACT-07).
 */
@Entity
@Table(name = "job_runs")
public class JobRun {

	private static final int MAX_ERROR_LENGTH = 1000;
	private static final int MAX_INSTANCE_ID_LENGTH = 100;

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Enumerated(EnumType.STRING)
	@Column(name = "job_name", nullable = false, length = 50)
	private JobName jobName;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private JobRunStatus status = JobRunStatus.RUNNING;

	@Column(name = "started_at", nullable = false, updatable = false)
	private Instant startedAt;

	@Column(name = "finished_at")
	private Instant finishedAt;

	@Column(name = "processed_count", nullable = false)
	private int processedCount;

	@Column(name = "error_message", length = MAX_ERROR_LENGTH)
	private String errorMessage;

	@Column(name = "instance_id", length = MAX_INSTANCE_ID_LENGTH)
	private String instanceId;

	protected JobRun() {
	}

	/**
	 * Creates a new {@code RUNNING} job run entry.
	 *
	 * @param jobName    canonical job identifier
	 * @param instanceId node/host identifier executing the job
	 * @param startedAt  UTC start timestamp
	 * @return new {@link JobRun} instance
	 */
	public static JobRun started(JobName jobName, String instanceId, Instant startedAt) {
		JobRun run = new JobRun();
		run.jobName = jobName;
		run.status = JobRunStatus.RUNNING;
		run.startedAt = startedAt;
		run.processedCount = 0;
		run.instanceId = truncate(instanceId, MAX_INSTANCE_ID_LENGTH);
		return run;
	}

	/** Marks this job run as {@code SUCCESS} with the number of processed items. */
	public void markSuccess(Instant finishedAt, int processedCount) {
		this.status = JobRunStatus.SUCCESS;
		this.finishedAt = finishedAt.isBefore(startedAt) ? startedAt : finishedAt;
		this.processedCount = Math.max(0, processedCount);
	}

	/** Marks this job run as {@code FAILED} with a truncated error summary. */
	public void markFailed(Instant finishedAt, String errorMessage) {
		this.status = JobRunStatus.FAILED;
		this.finishedAt = finishedAt.isBefore(startedAt) ? startedAt : finishedAt;
		this.errorMessage = truncate(errorMessage, MAX_ERROR_LENGTH);
	}

	/** Returns the generated UUID of this job run. */
	public UUID getId() {
		return id;
	}

	/** Returns the canonical job name. */
	public JobName getJobName() {
		return jobName;
	}

	/** Returns the current run status. */
	public JobRunStatus getStatus() {
		return status;
	}

	/** Returns the UTC start timestamp. */
	public Instant getStartedAt() {
		return startedAt;
	}

	/** Returns the UTC finish timestamp, or {@code null} while still {@code RUNNING}. */
	public Instant getFinishedAt() {
		return finishedAt;
	}

	/** Returns the number of processed records. */
	public int getProcessedCount() {
		return processedCount;
	}

	/** Returns the truncated error message if failed. */
	public String getErrorMessage() {
		return errorMessage;
	}

	/** Returns the executing node identifier. */
	public String getInstanceId() {
		return instanceId;
	}

	private static String truncate(String value, int maxLength) {
		if (value == null) {
			return null;
		}
		return value.length() <= maxLength ? value : value.substring(0, maxLength);
	}

}
