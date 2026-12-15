package com.mediq.verification.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.verification.LicenseFileRepository;
import com.mediq.verification.LicenseFileRepository.DueLicenseFileProjection;
import com.mediq.verification.LicensePurgeService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Default implementation of {@link LicensePurgeService} following DB-05 §4.4: claim verifications under
 * {@code FOR UPDATE SKIP LOCKED} in a committed transaction, delete MinIO private objects outside DB locks, and then
 * stamp {@code purged_at} while clearing PII-bearing {@code original_filename}.
 */
@Service
public class LicensePurgeServiceImpl implements LicensePurgeService {

	private final LicenseFileRepository licenseFileRepository;
	private final StorageAdapter storageAdapter;
	private final TransactionOperations transactions;
	private final Clock clock;

	/** Creates the purge service backed by {@link LicenseFileRepository} and MinIO private storage. */
	public LicensePurgeServiceImpl(LicenseFileRepository licenseFileRepository, StorageAdapter storageAdapter,
			TransactionOperations transactions, Clock clock) {
		this.licenseFileRepository = licenseFileRepository;
		this.storageAdapter = storageAdapter;
		this.transactions = transactions;
		this.clock = clock;
	}

	/**
	 * Deliberately not {@code @Transactional}: claims due files and commits {@code license_files_purge_started_at}
	 * before calling MinIO, then marks only successfully deleted files as purged.
	 */
	@Override
	public int purgeExpiredLicenseFiles(int batchSize) {
		if (batchSize <= 0) {
			return 0;
		}
		List<DueLicenseFileProjection> dueFiles = transactions
			.execute(status -> licenseFileRepository.claimDueFiles(clock.instant(), batchSize));
		if (dueFiles == null || dueFiles.isEmpty()) {
			return 0;
		}

		List<UUID> purgedIds = new ArrayList<>(dueFiles.size());
		try {
			for (DueLicenseFileProjection file : dueFiles) {
				storageAdapter.deletePrivateObject(file.getObjectKey());
				purgedIds.add(file.getId());
			}
		}
		finally {
			if (!purgedIds.isEmpty()) {
				transactions.executeWithoutResult(
						status -> licenseFileRepository.markFilesPurged(purgedIds, Instant.now(clock)));
			}
		}
		return purgedIds.size();
	}

}
