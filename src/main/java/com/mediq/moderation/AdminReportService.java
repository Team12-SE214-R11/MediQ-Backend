package com.mediq.moderation;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.moderation.dto.ReportDetail;
import com.mediq.moderation.dto.ReportSummary;
import com.mediq.moderation.dto.ReportTransitionResponse;
import com.mediq.moderation.dto.ReportedImagesResponse;
import com.mediq.moderation.entity.Report;

/**
 * Administrative service contract for moderating violation reports (API-ADM-02..08, UC-ADM-002..007).
 */
public interface AdminReportService {

	/** Lists reports in the moderation queue filtered by optional criteria (API-ADM-02). */
	PaginationResponse<ReportSummary> listReports(PageQuery query, Report.Status status, Report.TargetType targetType,
			UUID relatedUserId);

	/** Loads full administrative detail, projected status history, and target context for a report (API-ADM-03). */
	ReportDetail getReportDetail(UUID reportId);

	/** Loads {@code CONFIRMED} images attached to an active reported content item (API-ADM-08). */
	ReportedImagesResponse getReportedImages(UUID reportId);

	/** Transitions a {@code PENDING} report to {@code REVIEWING} (API-ADM-04). */
	ReportTransitionResponse startReview(UUID adminId, UUID reportId, String ipAddress);

	/** Transitions a {@code REVIEWING} report to {@code RESOLVED} and notifies both parties (API-ADM-05). */
	ReportTransitionResponse resolveReport(UUID adminId, UUID reportId, String ipAddress);

	/** Transitions a {@code REVIEWING} report to {@code REJECTED} and notifies the reporter (API-ADM-06). */
	ReportTransitionResponse rejectReport(UUID adminId, UUID reportId, String ipAddress);

	/** Reopens a {@code REJECTED} report back to {@code REVIEWING} and notifies the reporter (API-ADM-07). */
	ReportTransitionResponse reopenReport(UUID adminId, UUID reportId, String ipAddress);

}
