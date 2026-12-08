package com.mediq.verification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import java.util.Map;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.common.storage.StorageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.support.TransactionOperations;

/** Unit tests for {@link LicensePurgeServiceImpl}. */
@ExtendWith(MockitoExtension.class)
class LicensePurgeServiceImplTest {

	private static final Instant FIXED_NOW = Instant.parse("2026-04-10T02:00:00Z");

	@Mock
	private NamedParameterJdbcTemplate jdbcTemplate;

	@Mock
	private StorageAdapter storageAdapter;

	private LicensePurgeServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new LicensePurgeServiceImpl(jdbcTemplate, storageAdapter, TransactionOperations.withoutTransaction(),
				Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
	}

	@Test
	@SuppressWarnings("unchecked")
	void returnsZeroWithoutCallingStorageWhenNoFilesAreDue() {
		when(jdbcTemplate.query(any(String.class), any(SqlParameterSource.class), any(RowMapper.class)))
				.thenReturn(List.of());

		int purged = service.purgeExpiredLicenseFiles(20);

		assertThat(purged).isZero();
		verifyNoInteractions(storageAdapter);
	}

	@Test
	void returnsZeroImmediatelyWhenBatchSizeIsNonPositive() {
		int purged = service.purgeExpiredLicenseFiles(0);

		assertThat(purged).isZero();
		verifyNoInteractions(jdbcTemplate, storageAdapter);
	}

	@Test
	@SuppressWarnings("unchecked")
	void claimsDeletesFromPrivateBucketAndMarksPurgedInOrder() {
		UUID file1 = UUID.randomUUID();
		UUID file2 = UUID.randomUUID();
		when(jdbcTemplate.query(any(String.class), any(SqlParameterSource.class), any(RowMapper.class)))
				.thenReturn(List.of(new LicensePurgeServiceImpl.DueLicenseFile(file1, "licenses/v1/a.pdf"),
						new LicensePurgeServiceImpl.DueLicenseFile(file2, "licenses/v1/b.png")));

		int purged = service.purgeExpiredLicenseFiles(20);

		assertThat(purged).isEqualTo(2);
		InOrder order = inOrder(jdbcTemplate, storageAdapter);
		order.verify(jdbcTemplate).query(any(String.class), any(SqlParameterSource.class), any(RowMapper.class));
		order.verify(storageAdapter).deletePrivateObject("licenses/v1/a.pdf");
		order.verify(storageAdapter).deletePrivateObject("licenses/v1/b.png");
		ArgumentCaptor<Map<String, Object>> paramsCaptor = ArgumentCaptor.forClass(Map.class);
		order.verify(jdbcTemplate).update(any(String.class), paramsCaptor.capture());
		assertThat(paramsCaptor.getValue().get("ids")).isEqualTo(List.of(file1, file2));
	}

	@Test
	@SuppressWarnings("unchecked")
	void marksAlreadyDeletedFilesPurgedWhenLaterMinioDeleteFails() {
		UUID file1 = UUID.randomUUID();
		UUID file2 = UUID.randomUUID();
		when(jdbcTemplate.query(any(String.class), any(SqlParameterSource.class), any(RowMapper.class)))
				.thenReturn(List.of(new LicensePurgeServiceImpl.DueLicenseFile(file1, "licenses/v1/a.pdf"),
						new LicensePurgeServiceImpl.DueLicenseFile(file2, "licenses/v1/b.png")));
		doNothing().when(storageAdapter).deletePrivateObject("licenses/v1/a.pdf");
		doThrow(new StorageException("minio timeout", new RuntimeException("timeout"))).when(storageAdapter)
				.deletePrivateObject("licenses/v1/b.png");

		assertThatThrownBy(() -> service.purgeExpiredLicenseFiles(20))
				.isInstanceOf(StorageException.class)
				.hasMessageContaining("minio timeout");

		ArgumentCaptor<Map<String, Object>> paramsCaptor = ArgumentCaptor.forClass(Map.class);
		verify(jdbcTemplate).update(any(String.class), paramsCaptor.capture());
		assertThat(paramsCaptor.getValue().get("ids")).isEqualTo(List.of(file1));
	}

}
