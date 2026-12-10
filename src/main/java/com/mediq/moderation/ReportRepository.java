package com.mediq.moderation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.moderation.entity.Report;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<Report, UUID> {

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

	@Query(value = """
			select distinct reporter_id from reports
			where target_type = 'COMMENT' and target_id = :commentId and status in ('PENDING', 'REVIEWING')
			""", nativeQuery = true)
	List<UUID> findOpenCommentReporters(@Param("commentId") UUID commentId);

	@Query(value = """
			with resolved as (
				update reports set status = 'RESOLVED', resolution_note = :note, reviewed_at = statement_timestamp()
				where target_type = 'COMMENT' and target_id = :commentId and status in ('PENDING', 'REVIEWING')
				returning id, reporter_id
			)
			select id, reporter_id as "reporterId" from resolved
			""", nativeQuery = true)
	List<ResolvedCommentReport> resolveOpenAgainstComment(@Param("commentId") UUID commentId,
			@Param("note") String note);

	interface ResolvedCommentReport {
		UUID getId();
		UUID getReporterId();
	}

}
