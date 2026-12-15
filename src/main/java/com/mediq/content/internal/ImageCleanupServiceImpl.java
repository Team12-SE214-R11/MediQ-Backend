package com.mediq.content.internal;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.content.ImageCleanupService;
import com.mediq.content.ImageRepository;
import com.mediq.content.ImageRepository.OrphanedImageProjection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Three-step orphan image cleaner that keeps MinIO deletions outside PostgreSQL transactions (DB-05 §4.3).
 */
@Service
public class ImageCleanupServiceImpl implements ImageCleanupService {

	private static final Logger log = LoggerFactory.getLogger(ImageCleanupServiceImpl.class);

	private final ImageRepository imageRepository;
	private final StorageAdapter storage;
	private final TransactionOperations transactions;
	private final Clock clock;

	/** Creates an orphan image cleanup service. */
	public ImageCleanupServiceImpl(ImageRepository imageRepository, StorageAdapter storage,
			TransactionOperations transactions, Clock clock) {
		this.imageRepository = imageRepository;
		this.storage = storage;
		this.transactions = transactions;
		this.clock = clock;
	}

	/** Marks stale {@code PENDING} images as {@code ORPHANED}, purges MinIO variants, and deletes their DB rows. */
	@Override
	public int cleanupOrphanedImages(Duration maxPendingAge, int batchSize) {
		transactions.executeWithoutResult(
				status -> imageRepository.markExpiredPendingAsOrphaned(clock.instant().minus(maxPendingAge), batchSize));

		List<OrphanedImageProjection> batch = transactions
			.execute(status -> imageRepository.findOrphanedBatch(batchSize));
		if (batch == null || batch.isEmpty()) {
			return 0;
		}

		List<UUID> purgedIds = new ArrayList<>(batch.size());
		for (OrphanedImageProjection image : batch) {
			try {
				storage.deletePublicObjects(
						List.of(image.getOriginalKey(), image.getDisplayKey(), image.getThumbnailKey()));
				purgedIds.add(image.getId());
			}
			catch (RuntimeException ex) {
				log.warn("Failed to purge MinIO objects for orphaned image {}; will retry on next run",
						image.getId(), ex);
			}
		}

		if (purgedIds.isEmpty()) {
			return 0;
		}
		Integer deleted = transactions.execute(status -> imageRepository.deleteOrphanedByIds(purgedIds));
		return deleted == null ? 0 : deleted;
	}

}
