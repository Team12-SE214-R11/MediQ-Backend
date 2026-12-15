package com.mediq.content;

import java.time.Duration;

/**
 * Public service contract for cleaning up expired unattached ({@code PENDING}/{@code ORPHANED}) images (BR-10, FR-13).
 */
public interface ImageCleanupService {

	/**
	 * Marks stale {@code PENDING} images older than {@code maxPendingAge} as {@code ORPHANED}, removes their
	 * MinIO objects outside database transactions, and deletes the {@code ORPHANED} rows. Each run marks one
	 * batch of expired uploads and scans orphans uploaded by the start of the run in pages of {@code batchSize}.
	 * Failed images remain eligible for the next run.
	 *
	 * @param maxPendingAge age threshold after which {@code PENDING} images become {@code ORPHANED}
	 * @param batchSize     maximum number of images to process per batch
	 * @return number of {@code ORPHANED} image rows deleted
	 * @throws IllegalStateException if all attempted images failed to purge
	 */
	int cleanupOrphanedImages(Duration maxPendingAge, int batchSize);

}
