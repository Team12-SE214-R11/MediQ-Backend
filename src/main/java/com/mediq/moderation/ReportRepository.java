package com.mediq.moderation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.moderation.entity.Report;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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

	/**
	 * Locks and returns the open (PENDING or REVIEWING) reports against one question, article or comment, oldest first.
	 * An {@code @Modifying} query cannot return ids, so callers read the reports here (they need {@code id} and
	 * {@code reporterId} to notify) and then call {@link #resolveOpenAgainstContent}. The row lock stops an Admin from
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
	List<Report> lockOpenAgainstContent(@Param("targetType") Report.TargetType targetType,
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

}
