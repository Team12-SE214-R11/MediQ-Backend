package com.mediq.job;

import java.time.Duration;

import com.mediq.common.mail.EmailOutboxService;
import com.mediq.job.internal.JobRunTracker;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled job {@code EMAIL_OUTBOX_RETRY}: closes expired pending rows, dispatches due retries, and purges
 * completed outbox rows older than 7 days (FR-09, DB-05 §4.6).
 */
@Component
public class EmailOutboxRetryJob {

	private static final int MAINTENANCE_BATCH_SIZE = 200;
	private static final Duration RETENTION_PERIOD = Duration.ofDays(7);

	private final EmailOutboxService outboxService;
	private final JobRunTracker jobRunTracker;

	/** Creates the scheduled email outbox maintenance and retry job. */
	public EmailOutboxRetryJob(EmailOutboxService outboxService, JobRunTracker jobRunTracker) {
		this.outboxService = outboxService;
		this.jobRunTracker = jobRunTracker;
	}

	/** Runs periodically under ShedLock and records each execution in {@code job_runs}. */
	@Scheduled(fixedDelayString = "${mediq.mail.outbox.poll-delay}")
	@SchedulerLock(name = "EMAIL_OUTBOX_RETRY", lockAtMostFor = "PT5M", lockAtLeastFor = "PT2S")
	public void run() {
		jobRunTracker.track(JobName.EMAIL_OUTBOX_RETRY, () -> {
			int expired = outboxService.expireOverduePending(MAINTENANCE_BATCH_SIZE);
			int dispatched = outboxService.dispatchDueEmails();
			int purged = outboxService.purgeCompletedOlderThan(RETENTION_PERIOD, MAINTENANCE_BATCH_SIZE);
			return expired + dispatched + purged;
		});
	}

}
