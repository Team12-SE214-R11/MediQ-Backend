package com.mediq.job;

import com.mediq.job.internal.JobRunTracker;
import com.mediq.user.UserAccountService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled job {@code ACCOUNT_AUTO_UNSUSPEND}: reactivates temporarily suspended accounts whose
 * {@code suspended_until} timestamp has passed (FR-10, BR-22, REQ-ADM-010, DB-05 §4.5).
 */
@Component
public class AccountAutoUnsuspendJob {

	private static final int BATCH_SIZE = 200;

	private final UserAccountService userAccountService;
	private final JobRunTracker jobRunTracker;

	/** Creates the scheduled auto-unsuspend job. */
	public AccountAutoUnsuspendJob(UserAccountService userAccountService, JobRunTracker jobRunTracker) {
		this.userAccountService = userAccountService;
		this.jobRunTracker = jobRunTracker;
	}

	/** Runs every minute under ShedLock without writing audit logs (REQ-ADM-010). */
	@Scheduled(fixedDelay = 60_000L)
	@SchedulerLock(name = "ACCOUNT_AUTO_UNSUSPEND", lockAtMostFor = "PT2M", lockAtLeastFor = "PT10S")
	public void run() {
		jobRunTracker.track(JobName.ACCOUNT_AUTO_UNSUSPEND,
				() -> userAccountService.autoUnsuspendExpiredAccounts(BATCH_SIZE));
	}

}
