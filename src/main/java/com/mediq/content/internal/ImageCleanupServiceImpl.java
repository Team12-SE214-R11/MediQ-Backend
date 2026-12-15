package com.mediq.content.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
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
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public int cleanupOrphanedImages(Duration maxPendingAge, int batchSize) {
		if (maxPendingAge.isNegative() || maxPendingAge.isZero() || batchSize < 1) {
			throw new IllegalArgumentException("Pending age and cleanup batch size must be positive");
		}
		Instant startedAt = clock.instant();
		transactions.executeWithoutResult(
				status -> imageRepository.markExpiredPendingAsOrphaned(startedAt.minus(maxPendingAge), batchSize));

		int deleted = 0;
		int attempted = 0;
		int failed = 0;
		List<OrphanedImageProjection> batch = loadBatch(startedAt, null, null, batchSize);
		while (!batch.isEmpty()) {
			attempted += batch.size();
			List<UUID> purgedIds = new ArrayList<>(batch.size());
			for (OrphanedImageProjection image : batch) {
				try {
					storage.deletePublicObjects(OrphanImageKeys.forDeletion(image));
					purgedIds.add(image.getId());
				}
				catch (RuntimeException ex) {
					// A storage exception can contain object keys. Record only the image ID.
					log.warn("Could not purge orphaned image {}; will retry on the next run", image.getId());
					failed++;
				}
			}
			if (!purgedIds.isEmpty()) {
				deleted += transactions.execute(status -> imageRepository.deleteOrphanedByIds(purgedIds));
			}
			if (batch.size() < batchSize) {
				break;
			}
			OrphanedImageProjection last = batch.getLast();
			batch = loadBatch(startedAt, last.getUploadedAt(), last.getId(), batchSize);
		}
		if (failed > 0 && failed == attempted) {
			throw new IllegalStateException("All orphan image purge attempts failed (" + attempted + ")");
		}
		return deleted;
	}

	private List<OrphanedImageProjection> loadBatch(Instant startedAt, Instant afterTime, UUID afterId, int batchSize) {
		return transactions.execute(status -> imageRepository.findOrphanedBatch(startedAt, afterTime, afterId, batchSize));
	}

}
