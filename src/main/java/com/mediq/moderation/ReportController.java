package com.mediq.moderation;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.moderation.dto.ReportCreated;
import com.mediq.moderation.dto.SubmitReportRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Member-only report submission endpoint under {@code /api/v1/reports} (API-ADM-01, UC-ADM-001).
 */
@RestController
@RequestMapping("/reports")
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class ReportController {

	private final ReportService reportService;

	/** Creates the controller backed by {@link ReportService}. */
	public ReportController(ReportService reportService) {
		this.reportService = reportService;
	}

	/** Submits a new violation report against a question, article, comment, or member account (API-ADM-01). */
	@PostMapping
	public ResponseEntity<ReportCreated> submitReport(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody SubmitReportRequest request) {
		if (!request.unknownFieldNames().isEmpty()) {
			throw AppException.validation(request.unknownFieldNames().iterator().next(), FieldErrorCode.INVALID_FORMAT);
		}
		ReportCreated created = reportService.submitReport(UUID.fromString(jwt.getSubject()), request.getTargetType(),
				request.getTargetId(), request.getReason());
		return ResponseEntity.status(HttpStatus.CREATED).body(created);
	}

}
