package com.mediq.verification;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.verification.dto.AdminVerificationDetail;
import com.mediq.verification.dto.AdminVerificationItem;
import com.mediq.verification.dto.ReopenResult;
import com.mediq.verification.dto.ReviewDecision;
import com.mediq.verification.dto.ReviewReasonRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Review endpoints under {@code /api/v1/admin/verification-requests}. */
@RestController
@RequestMapping("/admin/verification-requests")
@PreAuthorize("hasRole('ADMIN')")
public class AdminVerificationController {

	private final AdminVerificationService service;

	public AdminVerificationController(AdminVerificationService service) {
		this.service = service;
	}

	@GetMapping
	public PaginationResponse<AdminVerificationItem> list(
			@RequestParam(defaultValue = "PENDING") VerificationStatus status,
			@RequestParam(required = false) VerificationType type, @Valid PageQuery query) {
		return service.list(status, type, query);
	}

	/** Holds the full licence number and file URLs, so it must not be cached. */
	@GetMapping("/{requestId}")
	public ResponseEntity<AdminVerificationDetail> get(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID requestId) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(service.get(adminId(jwt), requestId));
	}

	@PostMapping("/{requestId}/approve")
	public ReviewDecision approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
			HttpServletRequest http) {
		return service.approve(adminId(jwt), requestId, http.getRemoteAddr());
	}

	@PostMapping("/{requestId}/reject")
	public ReviewDecision reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
			@Valid @RequestBody ReviewReasonRequest request, HttpServletRequest http) {
		return service.reject(adminId(jwt), requestId, request.reason(), http.getRemoteAddr());
	}

	@PostMapping("/{requestId}/revoke")
	public ReviewDecision revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
			@Valid @RequestBody ReviewReasonRequest request, HttpServletRequest http) {
		return service.revoke(adminId(jwt), requestId, request.reason(), http.getRemoteAddr());
	}

	@PostMapping("/{requestId}/reopen")
	public ReopenResult reopen(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId,
			HttpServletRequest http) {
		return service.reopen(adminId(jwt), requestId, http.getRemoteAddr());
	}

	private static UUID adminId(Jwt jwt) {
		return UUID.fromString(jwt.getSubject());
	}

}
