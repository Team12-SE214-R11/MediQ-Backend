package com.mediq.verification;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.mediq.verification.entity.LicenseFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data repository for {@link LicenseFile} attachments and purge claims (DB-05 §4.4).
 */
public interface LicenseFileRepository extends JpaRepository<LicenseFile, UUID> {

	/**
	 * Claims up to {@code batchSize} due verifications using {@code FOR UPDATE SKIP LOCKED}, records
	 * {@code license_files_purge_started_at}, and returns unpurged license file keys for MinIO deletion.
	 */
	@Query(value = """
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
			""", nativeQuery = true)
	List<DueLicenseFileProjection> claimDueFiles(@Param("now") Instant now, @Param("batchSize") int batchSize);

	/** Stamps {@code purged_at} and clears PII-bearing {@code original_filename} after MinIO deletion. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("""
			update LicenseFile lf
			   set lf.purgedAt = :now,
			       lf.originalFilename = null
			 where lf.id in :ids
			   and lf.purgedAt is null
			""")
	int markFilesPurged(@Param("ids") Collection<UUID> ids, @Param("now") Instant now);

	/** Projection of a claimed license file awaiting physical deletion in {@code mediq-private}. */
	interface DueLicenseFileProjection {

		UUID getId();

		String getObjectKey();

	}

}
