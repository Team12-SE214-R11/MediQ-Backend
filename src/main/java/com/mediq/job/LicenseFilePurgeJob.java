package com.mediq.job;

import com.mediq.job.internal.JobRunTracker;
import com.mediq.verification.LicensePurgeService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled job {@code LICENSE_FILE_PURGE}: purges expired (30-day) and deleted-account doctor verification license
 * files from MinIO private storage daily at 02:00 UTC (BR-28, BR-33, DB-05 §4.4).
 */
@Component
public class LicenseFilePurgeJob {

	private static final int BATCH_SIZE = 20;

	private final LicensePurgeService licensePurgeService;
	private final JobRunTracker jobRunTracker;

	/** Creates the scheduled license file purge job. */
	public LicenseFilePurgeJob(LicensePurgeService licensePurgeService, JobRunTracker jobRunTracker) {
		this.licensePurgeService = licensePurgeService;
		this.jobRunTracker = jobRunTracker;
	}

	/** Runs daily at 02:00 UTC under ShedLock and records each execution in {@code job_runs}. */
	@Scheduled(cron = "0 0 2 * * *", zone = "UTC")
	@SchedulerLock(name = "LICENSE_FILE_PURGE", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
	public void run() {
		jobRunTracker.track(JobName.LICENSE_FILE_PURGE,
				() -> licensePurgeService.purgeExpiredLicenseFiles(BATCH_SIZE));
	}

}
