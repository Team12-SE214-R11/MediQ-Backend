package com.mediq.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
		OrphanedImageProjection okProj = projection(okId);
		OrphanedImageProjection failedProj = projection(failedId);

		when(imageRepository.findOrphanedBatch(FIXED_NOW, null, null, 200)).thenReturn(List.of(okProj, failedProj));
		doThrow(new StorageException("minio timeout", null)).when(storage)
			.deletePublicObjects(keys(failedId));
		when(imageRepository.deleteOrphanedByIds(List.of(okId))).thenReturn(1);

		int deleted = service.cleanupOrphanedImages(Duration.ofHours(1), 200);

		assertThat(deleted).isEqualTo(1);
		verify(imageRepository).markExpiredPendingAsOrphaned(FIXED_NOW.minus(Duration.ofHours(1)), 200);
		verify(storage).deletePublicObjects(keys(okId));
		verify(imageRepository).deleteOrphanedByIds(List.of(okId));
	}

	@Test
	void cleanupReturnsZeroWhenNoOrphanedImagesExist() {
		when(imageRepository.findOrphanedBatch(FIXED_NOW, null, null, 200)).thenReturn(List.of());

		int deleted = service.cleanupOrphanedImages(Duration.ofHours(1), 200);

		assertThat(deleted).isZero();
		verify(storage, never()).deletePublicObjects(any());
		verify(imageRepository, never()).deleteOrphanedByIds(any());
	}

	@Test
	void advancesPastAFailedPageWithTheSameTimestampAndRetriesFromTheBeginningNextRun() {
		UUID firstId = UUID.fromString("00000000-0000-4000-8000-000000000001");
		UUID nextId = UUID.fromString("00000000-0000-4000-8000-000000000002");
		var first = projection(firstId);
		var next = projection(nextId);

		when(imageRepository.findOrphanedBatch(FIXED_NOW, null, null, 1)).thenReturn(List.of(first));
		when(imageRepository.findOrphanedBatch(FIXED_NOW, FIXED_NOW, firstId, 1))
			.thenReturn(List.of(next)).thenReturn(List.of());
		doThrow(new StorageException("failed key must stay private", null)).doNothing()
			.when(storage).deletePublicObjects(keys(firstId));
		when(imageRepository.deleteOrphanedByIds(List.of(nextId))).thenReturn(1);
		when(imageRepository.deleteOrphanedByIds(List.of(firstId))).thenReturn(1);

		assertThat(service.cleanupOrphanedImages(Duration.ofHours(1), 1)).isEqualTo(1);
		verify(imageRepository, never()).deleteOrphanedByIds(List.of(firstId));
		verify(imageRepository).deleteOrphanedByIds(List.of(nextId));
		assertThat(service.cleanupOrphanedImages(Duration.ofHours(1), 1)).isEqualTo(1);
		verify(imageRepository).deleteOrphanedByIds(List.of(firstId));
	}

	@Test
	void reportsATotalFailureAfterTryingEveryItemWithoutExposingStorageDetails() {
		var image = projection(UUID.randomUUID());
		when(imageRepository.findOrphanedBatch(FIXED_NOW, null, null, 2)).thenReturn(List.of(image));
		doThrow(new StorageException("error with private key", null)).when(storage).deletePublicObjects(any());

		assertThatThrownBy(() -> service.cleanupOrphanedImages(Duration.ofHours(1), 2))
			.isInstanceOf(IllegalStateException.class).hasMessage("All orphan image purge attempts failed (1)");
		verify(imageRepository, never()).deleteOrphanedByIds(any());
	}

	@Test
	void rejectsForeignOrMalformedKeysBeforeDeletingAnyObjectOfThatImage() {
		UUID id = UUID.randomUUID();
		String own = "content/" + id + "/";
		String foreign = "content/" + UUID.randomUUID() + "/display.jpg";
		List<OrphanedImageProjection> bad = List.of(
				projection(id, own + "original.jpg", foreign, own + "thumbnail.jpg"),
				projection(id, own + "original.jpg", own + "display.exe", own + "thumbnail.jpg"),
				projection(id, own + "original.jpg", own + "original.jpg", own + "thumbnail.jpg"),
				projection(id, own + "original.jpg", own + "display.jpg", null));
		for (OrphanedImageProjection image : bad) {
			when(imageRepository.findOrphanedBatch(FIXED_NOW, null, null, 2)).thenReturn(List.of(image));

			assertThatThrownBy(() -> service.cleanupOrphanedImages(Duration.ofHours(1), 2))
				.isInstanceOf(IllegalStateException.class).hasMessage("All orphan image purge attempts failed (1)");
		}
		// The first key is valid in every case, so deleting it before validating the rest would show up here.
		verify(storage, never()).deletePublicObjects(any());
		verify(imageRepository, never()).deleteOrphanedByIds(any());
	}

	@Test
	void keepsPurgingValidImagesWhenAnotherImageHasAnInvalidKey() {
		UUID okId = UUID.randomUUID();
		UUID badId = UUID.randomUUID();
		String own = "content/" + badId + "/";
		var bad = projection(badId, own + "original.jpg", "content/" + okId + "/display.jpg", own + "thumbnail.jpg");
		var ok = projection(okId);
		when(imageRepository.findOrphanedBatch(FIXED_NOW, null, null, 2)).thenReturn(List.of(bad, ok));
		when(imageRepository.deleteOrphanedByIds(List.of(okId))).thenReturn(1);

		assertThat(service.cleanupOrphanedImages(Duration.ofHours(1), 2)).isEqualTo(1);
		verify(storage, times(1)).deletePublicObjects(any());
		verify(storage).deletePublicObjects(keys(okId));
		verify(imageRepository).deleteOrphanedByIds(List.of(okId));
	}

	private static List<String> keys(UUID id) {
		String prefix = "content/" + id + "/";
		return List.of(prefix + "original.jpg", prefix + "display.jpg", prefix + "thumbnail.jpg");
	}

	private static OrphanedImageProjection projection(UUID id) {
		List<String> keys = keys(id);
		return projection(id, keys.get(0), keys.get(1), keys.get(2));
	}

	private static OrphanedImageProjection projection(UUID id, String original, String display, String thumbnail) {
		OrphanedImageProjection image = mock(OrphanedImageProjection.class);
		when(image.getId()).thenReturn(id);
		when(image.getUploadedAt()).thenReturn(FIXED_NOW);
		when(image.getOriginalKey()).thenReturn(original);
		when(image.getDisplayKey()).thenReturn(display);
		when(image.getThumbnailKey()).thenReturn(thumbnail);
		return image;
	}

}
