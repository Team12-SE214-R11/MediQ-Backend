package com.mediq.moderation;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.moderation.entity.Report;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<Report, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from Report r where r.id = :id")
	Optional<Report> lockById(@Param("id") UUID id);

	/**
	 * Closes every open (PENDING or REVIEWING) report that targets the account, as the system: no admin handled it.
	 * Returns how many reports were closed.
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			update Report r
			set r.status = com.mediq.moderation.entity.Report.Status.RESOLVED,
			    r.resolutionNote = :note,
			    r.reviewedAt = :now
			where r.targetType = com.mediq.moderation.entity.Report.TargetType.ACCOUNT
			  and r.targetId = :accountId
			  and r.status in (com.mediq.moderation.entity.Report.Status.PENDING,
			                   com.mediq.moderation.entity.Report.Status.REVIEWING)
			""")
	int resolveOpenAgainstAccount(@Param("accountId") UUID accountId, @Param("note") String note,
			@Param("now") Instant now);

	/**
	 * Locks and returns the open (PENDING or REVIEWING) reports against one target, oldest first.
	 * An {@code @Modifying} query cannot return ids, so callers read the reports here (they need {@code id} and
	 * {@code reporterId} to notify) before resolving them. The row lock stops an Admin from
	 * closing one of them in between, which would notify a reporter about a report the Admin already handled.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			select r from Report r
			where r.targetType = :targetType
			  and r.targetId = :targetId
			  and r.status in (com.mediq.moderation.entity.Report.Status.PENDING,
			                   com.mediq.moderation.entity.Report.Status.REVIEWING)
			order by r.createdAt, r.id
			""")
	List<Report> lockOpenAgainstTarget(@Param("targetType") Report.TargetType targetType,
			@Param("targetId") UUID targetId);

	/**
	 * Closes every open report against one question, article or comment, as the system: {@code handled_by} stays
	 * empty. Returns how many reports were closed. It deliberately does not clear the persistence context, because
	 * the caller runs inside the transaction that soft-deletes the content.
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			update Report r
			set r.status = com.mediq.moderation.entity.Report.Status.RESOLVED,
			    r.resolutionNote = :note,
			    r.reviewedAt = :now
			where r.targetType = :targetType
			  and r.targetId = :targetId
			  and r.status in (com.mediq.moderation.entity.Report.Status.PENDING,
			                   com.mediq.moderation.entity.Report.Status.REVIEWING)
			""")
	int resolveOpenAgainstContent(@Param("targetType") Report.TargetType targetType,
			@Param("targetId") UUID targetId, @Param("note") String note, @Param("now") Instant now);

	/** Locks open reports targeting any of {@code targetIds} for a given {@code targetType}, oldest first. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			select r from Report r
			where r.targetType = :targetType
			  and r.targetId in :targetIds
			  and r.status in (com.mediq.moderation.entity.Report.Status.PENDING,
			                   com.mediq.moderation.entity.Report.Status.REVIEWING)
			order by r.createdAt, r.id
			""")
	List<Report> lockOpenAgainstContents(@Param("targetType") Report.TargetType targetType,
			@Param("targetIds") Collection<UUID> targetIds);

	/** Closes open reports targeting any of {@code targetIds} as handled by {@code adminId} during content removal. */
	@Modifying(flushAutomatically = true)
	@Query("""
			update Report r
			set r.status = com.mediq.moderation.entity.Report.Status.RESOLVED,
			    r.handledBy = :adminId,
			    r.resolutionNote = :note,
			    r.reviewedAt = :now
			where r.targetType = :targetType
			  and r.targetId in :targetIds
			  and r.status in (com.mediq.moderation.entity.Report.Status.PENDING,
			                   com.mediq.moderation.entity.Report.Status.REVIEWING)
			""")
	int resolveOpenAgainstContentsByAdmin(@Param("targetType") Report.TargetType targetType,
			@Param("targetIds") Collection<UUID> targetIds, @Param("adminId") UUID adminId,
			@Param("note") String note, @Param("now") Instant now);

	/** Checks whether the reporter already has an open report against the same target (API-ADM-01). */
	boolean existsByReporterIdAndTargetTypeAndTargetIdAndStatusIn(UUID reporterId, Report.TargetType targetType,
			UUID targetId, Collection<Report.Status> statuses);

	/** Counts reports in a given status for the admin dashboard (API-ADM-16). */
	long countByStatus(Report.Status status);

	/**
	 * Lists reports filtered by optional {@code status}, {@code targetType}, and {@code relatedUserId} (the reported
	 * account or reported content's author), ordered newest-first (API-ADM-02, UC-ADM-002).
	 */
	@Query(value = """
			SELECT r.*
			  FROM reports r
			  LEFT JOIN questions q ON r.target_type = 'QUESTION' AND q.id = r.target_id
			  LEFT JOIN articles  a ON r.target_type = 'ARTICLE'  AND a.id = r.target_id
			  LEFT JOIN comments  c ON r.target_type = 'COMMENT'  AND c.id = r.target_id
			 WHERE (CAST(:status AS varchar) IS NULL OR r.status = CAST(:status AS varchar))
			   AND (CAST(:targetType AS varchar) IS NULL OR r.target_type = CAST(:targetType AS varchar))
			   AND (
			       CAST(:relatedUserId AS uuid) IS NULL
			       OR (r.target_type = 'ACCOUNT'  AND r.target_id = CAST(:relatedUserId AS uuid))
			       OR (r.target_type = 'QUESTION' AND q.author_id = CAST(:relatedUserId AS uuid))
			       OR (r.target_type = 'ARTICLE'  AND a.author_id = CAST(:relatedUserId AS uuid))
			       OR (r.target_type = 'COMMENT'  AND c.author_id = CAST(:relatedUserId AS uuid))
			   )
			 ORDER BY r.created_at DESC, r.id DESC
			""", countQuery = """
			SELECT COUNT(*)
			  FROM reports r
			  LEFT JOIN questions q ON r.target_type = 'QUESTION' AND q.id = r.target_id
			  LEFT JOIN articles  a ON r.target_type = 'ARTICLE'  AND a.id = r.target_id
			  LEFT JOIN comments  c ON r.target_type = 'COMMENT'  AND c.id = r.target_id
			 WHERE (CAST(:status AS varchar) IS NULL OR r.status = CAST(:status AS varchar))
			   AND (CAST(:targetType AS varchar) IS NULL OR r.target_type = CAST(:targetType AS varchar))
			   AND (
			       CAST(:relatedUserId AS uuid) IS NULL
			       OR (r.target_type = 'ACCOUNT'  AND r.target_id = CAST(:relatedUserId AS uuid))
			       OR (r.target_type = 'QUESTION' AND q.author_id = CAST(:relatedUserId AS uuid))
			       OR (r.target_type = 'ARTICLE'  AND a.author_id = CAST(:relatedUserId AS uuid))
			       OR (r.target_type = 'COMMENT'  AND c.author_id = CAST(:relatedUserId AS uuid))
			   )
			""", nativeQuery = true)
	Page<Report> findQueue(@Param("status") String status, @Param("targetType") String targetType,
			@Param("relatedUserId") UUID relatedUserId, Pageable pageable);

}
