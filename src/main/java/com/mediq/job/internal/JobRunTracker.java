package com.mediq.job.internal;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.util.UUID;
import java.util.function.IntSupplier;

import com.mediq.job.JobName;
import com.mediq.job.JobRunRepository;
import com.mediq.job.entity.JobRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Shared execution wrapper that records {@code job_runs} lifecycle ({@code RUNNING} to {@code SUCCESS} or
 * {@code FAILED}) in independent short transactions for all scheduled jobs (DB-05 §4.2).
 */
@Component
public class JobRunTracker {

	private static final Logger log = LoggerFactory.getLogger(JobRunTracker.class);

	private final JobRunRepository jobRunRepository;
	private final TransactionTemplate requiresNewTx;
	private final Clock clock;
	private final String instanceId;

	/** Creates a tracker using {@code REQUIRES_NEW} transactions so job history persists even on job failure. */
	public JobRunTracker(JobRunRepository jobRunRepository, PlatformTransactionManager transactionManager, Clock clock) {
		this.jobRunRepository = jobRunRepository;
		this.clock = clock;
		this.requiresNewTx = new TransactionTemplate(transactionManager);
		this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.instanceId = resolveHostName();
	}

	/**
	 * Executes {@code task} while recording a {@code job_runs} row for {@code jobName}.
	 *
	 * @param jobName canonical scheduled job name
	 * @param task    job body returning the count of processed items
	 * @return count returned by {@code task}
	 */
	public int track(JobName jobName, IntSupplier task) {
		UUID runId = requiresNewTx.execute(
				status -> jobRunRepository.saveAndFlush(JobRun.started(jobName, instanceId, clock.instant())).getId());
		try {
			int processed = task.getAsInt();
			requiresNewTx.executeWithoutResult(status -> jobRunRepository.findById(runId).ifPresent(run -> {
				run.markSuccess(clock.instant(), processed);
				jobRunRepository.save(run);
			}));
			return processed;
		}
		catch (RuntimeException ex) {
			log.error("Scheduled job {} failed (runId={})", jobName, runId, ex);
			requiresNewTx.executeWithoutResult(status -> jobRunRepository.findById(runId).ifPresent(run -> {
				String message = ex.getClass().getSimpleName() + ": " + ex.getMessage();
				run.markFailed(clock.instant(), message);
				jobRunRepository.save(run);
			}));
			throw ex;
		}
	}

	private static String resolveHostName() {
		try {
			return InetAddress.getLocalHost().getHostName();
		}
		catch (UnknownHostException ex) {
			return "unknown";
		}
	}

}
