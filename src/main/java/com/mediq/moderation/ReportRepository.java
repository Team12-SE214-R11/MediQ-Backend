package com.mediq.moderation;

import java.time.Instant;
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

}
