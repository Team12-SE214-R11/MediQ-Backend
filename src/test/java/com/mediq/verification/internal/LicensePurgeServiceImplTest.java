package com.mediq.verification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.common.storage.StorageException;
import com.mediq.verification.LicenseFileRepository;
import com.mediq.verification.LicenseFileRepository.DueLicenseFileProjection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

/** Unit tests for {@link LicensePurgeServiceImpl}. */
@ExtendWith(MockitoExtension.class)
class LicensePurgeServiceImplTest {

	private static final Instant FIXED_NOW = Instant.parse("2026-04-10T02:00:00Z");

	@Mock
	private LicenseFileRepository licenseFileRepository;

	@Mock
	private StorageAdapter storageAdapter;

	private LicensePurgeServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new LicensePurgeServiceImpl(licenseFileRepository, storageAdapter,
				TransactionOperations.withoutTransaction(), Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
	}

	@Test
	void returnsZeroWithoutCallingStorageWhenNoFilesAreDue() {
		when(licenseFileRepository.claimDueFiles(any(Instant.class), anyInt())).thenReturn(List.of());

		int purged = service.purgeExpiredLicenseFiles(20);

		assertThat(purged).isZero();
		verifyNoInteractions(storageAdapter);
	}

	@Test
	void returnsZeroImmediatelyWhenBatchSizeIsNonPositive() {
		int purged = service.purgeExpiredLicenseFiles(0);

		assertThat(purged).isZero();
		verifyNoInteractions(licenseFileRepository, storageAdapter);
	}

	@Test
	void claimsDeletesFromPrivateBucketAndMarksPurgedInOrder() {
		UUID file1 = UUID.randomUUID();
		UUID file2 = UUID.randomUUID();
		when(licenseFileRepository.claimDueFiles(FIXED_NOW, 20)).thenReturn(List.of(
				projection(file1, "licenses/v1/a.pdf"), projection(file2, "licenses/v1/b.png")));

		int purged = service.purgeExpiredLicenseFiles(20);

		assertThat(purged).isEqualTo(2);
		InOrder order = inOrder(licenseFileRepository, storageAdapter);
		order.verify(licenseFileRepository).claimDueFiles(FIXED_NOW, 20);
		order.verify(storageAdapter).deletePrivateObject("licenses/v1/a.pdf");
		order.verify(storageAdapter).deletePrivateObject("licenses/v1/b.png");
		order.verify(licenseFileRepository).markFilesPurged(List.of(file1, file2), FIXED_NOW);
	}

	@Test
	void marksAlreadyDeletedFilesPurgedWhenLaterMinioDeleteFails() {
		UUID file1 = UUID.randomUUID();
		UUID file2 = UUID.randomUUID();
		when(licenseFileRepository.claimDueFiles(FIXED_NOW, 20)).thenReturn(List.of(
				projection(file1, "licenses/v1/a.pdf"), projection(file2, "licenses/v1/b.png")));
		doNothing().when(storageAdapter).deletePrivateObject("licenses/v1/a.pdf");
		doThrow(new StorageException("minio timeout", new RuntimeException("timeout"))).when(storageAdapter)
				.deletePrivateObject("licenses/v1/b.png");

		assertThatThrownBy(() -> service.purgeExpiredLicenseFiles(20))
				.isInstanceOf(StorageException.class)
				.hasMessageContaining("minio timeout");

		verify(licenseFileRepository).markFilesPurged(List.of(file1), FIXED_NOW);
	}

	private static DueLicenseFileProjection projection(UUID id, String objectKey) {
		return new DueLicenseFileProjection() {
			@Override
			public UUID getId() {
				return id;
			}

			@Override
			public String getObjectKey() {
				return objectKey;
			}
		};
	}

}
