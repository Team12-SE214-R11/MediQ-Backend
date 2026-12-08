package com.mediq.verification.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.storage.StorageAdapter;
import com.mediq.verification.LicensePurgeService;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Default implementation of {@link LicensePurgeService} following DB-05 §4.4: claim verifications under
 * {@code FOR UPDATE SKIP LOCKED} in a committed transaction, delete MinIO private objects outside DB locks, and then
 * stamp {@code purged_at} while clearing PII-bearing {@code original_filename}.
 */
@Service
public class LicensePurgeServiceImpl implements LicensePurgeService {

	private static final String CLAIM_DUE_FILES_SQL = """
			WITH due AS (
			    SELECT v.id
			      FROM doctor_verifications v
			     WHERE v.license_files_purge_at <= :now
			       AND EXISTS (
			           SELECT 1
			             FROM license_files lf
			            WHERE lf.verification_id = v.id
			              AND lf.purged_at IS NULL
			       )
			     ORDER BY v.license_files_purge_at, v.id
			     LIMIT :batchSize
			       FOR UPDATE SKIP LOCKED
			), claimed AS (
			    UPDATE doctor_verifications v
			       SET license_files_purge_started_at = COALESCE(v.license_files_purge_started_at, :now)
			      FROM due
			     WHERE v.id = due.id
			    RETURNING v.id
			)
			SELECT lf.id AS id, lf.object_key AS objectKey
			  FROM license_files lf
			  JOIN claimed v ON v.id = lf.verification_id
			 WHERE lf.purged_at IS NULL
			 ORDER BY lf.verification_id, lf.id
			""";

	private static final String MARK_PURGED_SQL = """
			UPDATE license_files
			   SET purged_at = :now,
			       original_filename = NULL
			 WHERE id IN (:ids)
			   AND purged_at IS NULL
			""";

	private final NamedParameterJdbcTemplate jdbcTemplate;
	private final StorageAdapter storageAdapter;
	private final TransactionOperations transactions;
	private final Clock clock;

	/** Creates the purge service with JDBC access, MinIO private storage, transaction template, and UTC clock. */
	public LicensePurgeServiceImpl(NamedParameterJdbcTemplate jdbcTemplate, StorageAdapter storageAdapter,
			TransactionOperations transactions, Clock clock) {
		this.jdbcTemplate = jdbcTemplate;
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
		List<DueLicenseFile> dueFiles = transactions.execute(status -> claimDueFiles(batchSize));
		if (dueFiles == null || dueFiles.isEmpty()) {
			return 0;
		}

		List<UUID> purgedIds = new ArrayList<>(dueFiles.size());
		try {
			for (DueLicenseFile file : dueFiles) {
				storageAdapter.deletePrivateObject(file.objectKey());
				purgedIds.add(file.id());
			}
		}
		finally {
			if (!purgedIds.isEmpty()) {
				transactions.executeWithoutResult(status -> markFilesPurged(purgedIds));
			}
		}
		return purgedIds.size();
	}

	/** Claims due verification rows with {@code FOR UPDATE SKIP LOCKED} and returns unpurged file keys. */
	private List<DueLicenseFile> claimDueFiles(int batchSize) {
		Timestamp now = Timestamp.from(clock.instant());
		MapSqlParameterSource params = new MapSqlParameterSource()
			.addValue("now", now)
			.addValue("batchSize", batchSize);
		return jdbcTemplate.query(CLAIM_DUE_FILES_SQL, params,
				(rs, rowNum) -> new DueLicenseFile(rs.getObject("id", UUID.class), rs.getString("objectKey")));
	}

	/** Records {@code purged_at} and clears {@code original_filename} for files deleted from MinIO. */
	private void markFilesPurged(List<UUID> purgedIds) {
		Timestamp now = Timestamp.from(Instant.now(clock));
		jdbcTemplate.update(MARK_PURGED_SQL, Map.of("now", now, "ids", purgedIds));
	}

	record DueLicenseFile(UUID id, String objectKey) {
	}

}
