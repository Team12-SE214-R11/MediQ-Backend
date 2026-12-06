package com.mediq.job;

import java.time.Duration;

import com.mediq.content.ImageCleanupService;
import com.mediq.job.internal.JobRunTracker;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled job {@code ORPHAN_IMAGE_CLEANUP}: purges unattached {@code PENDING} images older than 1 hour and
 * {@code ORPHANED} images from deleted accounts (BR-10, FR-13, DB-05 §4.3).
 */
@Component
public class OrphanImageCleanupJob {

	private static final Duration MAX_PENDING_AGE = Duration.ofHours(1);
	private static final int BATCH_SIZE = 200;

	private final ImageCleanupService imageCleanupService;
	private final JobRunTracker jobRunTracker;

	/** Creates the scheduled orphan image cleanup job. */
	public OrphanImageCleanupJob(ImageCleanupService imageCleanupService, JobRunTracker jobRunTracker) {
		this.imageCleanupService = imageCleanupService;
		this.jobRunTracker = jobRunTracker;
	}

	/** Runs every 10 minutes under ShedLock to mark stale pending images and purge their MinIO variants. */
	@Scheduled(fixedDelay = 600_000L)
	@SchedulerLock(name = "ORPHAN_IMAGE_CLEANUP", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
	public void run() {
		jobRunTracker.track(JobName.ORPHAN_IMAGE_CLEANUP,
				() -> imageCleanupService.cleanupOrphanedImages(MAX_PENDING_AGE, BATCH_SIZE));
	}

}
