package com.mediq.audit;

import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only audit log endpoints under {@code /api/v1/admin/audit-logs} (API-ADM-17, UC-ADM-015).
 */
@RestController
@RequestMapping("/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAuditLogController {

	private final AuditLogService auditLogService;

	/** Creates the controller backed by {@link AuditLogService}. */
	public AdminAuditLogController(AuditLogService auditLogService) {
		this.auditLogService = auditLogService;
	}

	/** Lists immutable audit log entries newest-first using 1-based offset pagination ({@code size <= 20}). */
	@GetMapping
	public PaginationResponse<AuditLogSummary> listAuditLogs(@Valid PageQuery query) {
		return auditLogService.listAuditLogs(query);
	}

}
