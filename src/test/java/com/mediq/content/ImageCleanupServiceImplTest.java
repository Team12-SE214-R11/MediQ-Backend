package com.mediq.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.common.storage.StorageException;
import com.mediq.content.ImageRepository.OrphanedImageProjection;
import com.mediq.content.internal.ImageCleanupServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

class ImageCleanupServiceImplTest {

	private static final Instant FIXED_NOW = Instant.parse("2026-12-06T04:00:00Z");

	private final ImageRepository imageRepository = mock(ImageRepository.class);
	private final StorageAdapter storage = mock(StorageAdapter.class);
	private final ImageCleanupServiceImpl service = new ImageCleanupServiceImpl(imageRepository, storage,
			TransactionOperations.withoutTransaction(), Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

	@Test
	void cleanupMarksPendingPurgesStorageAndDeletesOnlySucceededOrphanedRows() {
		UUID okId = UUID.randomUUID();
		UUID failedId = UUID.randomUUID();
		OrphanedImageProjection okProj = projection(okId, "orig-1", "disp-1", "thumb-1");
		OrphanedImageProjection failedProj = projection(failedId, "orig-2", "disp-2", "thumb-2");

		when(imageRepository.findOrphanedBatch(200)).thenReturn(List.of(okProj, failedProj));
		doThrow(new StorageException("minio timeout", null)).when(storage)
			.deletePublicObjects(List.of("orig-2", "disp-2", "thumb-2"));
		when(imageRepository.deleteOrphanedByIds(List.of(okId))).thenReturn(1);

		int deleted = service.cleanupOrphanedImages(Duration.ofHours(1), 200);

		assertThat(deleted).isEqualTo(1);
		verify(imageRepository).markExpiredPendingAsOrphaned(FIXED_NOW.minus(Duration.ofHours(1)), 200);
		verify(storage).deletePublicObjects(List.of("orig-1", "disp-1", "thumb-1"));
		verify(imageRepository).deleteOrphanedByIds(List.of(okId));
	}

	@Test
	void cleanupReturnsZeroWhenNoOrphanedImagesExist() {
		when(imageRepository.findOrphanedBatch(200)).thenReturn(List.of());

		int deleted = service.cleanupOrphanedImages(Duration.ofHours(1), 200);

		assertThat(deleted).isZero();
		verify(storage, never()).deletePublicObjects(any());
		verify(imageRepository, never()).deleteOrphanedByIds(any());
	}

	private static OrphanedImageProjection projection(UUID id, String orig, String disp, String thumb) {
		return new OrphanedImageProjection() {
			@Override
			public UUID getId() {
				return id;
			}

			@Override
			public String getOriginalKey() {
				return orig;
			}

			@Override
			public String getDisplayKey() {
				return disp;
			}

			@Override
			public String getThumbnailKey() {
				return thumb;
			}
		};
	}

}
