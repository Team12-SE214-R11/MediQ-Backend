package com.mediq.moderation;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.moderation.dto.ReportDetail;
import com.mediq.moderation.dto.ReportSummary;
import com.mediq.moderation.dto.ReportTransitionResponse;
import com.mediq.moderation.dto.ReportedImagesResponse;
import com.mediq.moderation.entity.Report;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only report moderation endpoints under {@code /api/v1/admin/reports} (API-ADM-02..08, UC-ADM-002..007).
 */
@RestController
@RequestMapping("/admin/reports")
@PreAuthorize("hasRole('ADMIN')")
public class AdminReportController {

	private final AdminReportService adminReportService;

	/** Creates the controller backed by {@link AdminReportService}. */
	public AdminReportController(AdminReportService adminReportService) {
		this.adminReportService = adminReportService;
	}

	/** Lists reports in the moderation queue filtered by optional criteria (API-ADM-02). */
	@GetMapping
	public PaginationResponse<ReportSummary> listReports(@Valid PageQuery query,
			@RequestParam(required = false) Report.Status status,
			@RequestParam(required = false) Report.TargetType targetType,
			@RequestParam(required = false) UUID relatedUserId) {
		return adminReportService.listReports(query, status, targetType, relatedUserId);
	}

	/** Loads full administrative detail, audit history, and target context for a report (API-ADM-03). */
	@GetMapping("/{reportId}")
	public ReportDetail getReportDetail(@PathVariable UUID reportId) {
		return adminReportService.getReportDetail(reportId);
	}

	/** Lists {@code CONFIRMED} images attached to an active reported content item (API-ADM-08). */
	@GetMapping("/{reportId}/images")
	public ReportedImagesResponse getReportedImages(@PathVariable UUID reportId) {
		return adminReportService.getReportedImages(reportId);
	}

	/** Transitions a {@code PENDING} report to {@code REVIEWING} (API-ADM-04). */
	@PostMapping("/{reportId}/review")
	public ReportTransitionResponse startReview(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
			HttpServletRequest httpRequest) {
		return adminReportService.startReview(UUID.fromString(jwt.getSubject()), reportId, httpRequest.getRemoteAddr());
	}

	/** Transitions a {@code REVIEWING} report to {@code RESOLVED} (API-ADM-05). */
	@PostMapping("/{reportId}/resolve")
	public ReportTransitionResponse resolveReport(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
			HttpServletRequest httpRequest) {
		return adminReportService.resolveReport(UUID.fromString(jwt.getSubject()), reportId,
				httpRequest.getRemoteAddr());
	}

	/** Transitions a {@code REVIEWING} report to {@code REJECTED} (API-ADM-06). */
	@PostMapping("/{reportId}/reject")
	public ReportTransitionResponse rejectReport(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
			HttpServletRequest httpRequest) {
		return adminReportService.rejectReport(UUID.fromString(jwt.getSubject()), reportId,
				httpRequest.getRemoteAddr());
	}

	/** Reopens a {@code REJECTED} report back to {@code REVIEWING} (API-ADM-07). */
	@PostMapping("/{reportId}/reopen")
	public ReportTransitionResponse reopenReport(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
			HttpServletRequest httpRequest) {
		return adminReportService.reopenReport(UUID.fromString(jwt.getSubject()), reportId,
				httpRequest.getRemoteAddr());
	}

}
