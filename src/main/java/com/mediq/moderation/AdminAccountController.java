package com.mediq.moderation;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.moderation.dto.AdminAccountDetail;
import com.mediq.moderation.dto.AdminAccountSummary;
import com.mediq.moderation.dto.SuspendAccountRequest;
import com.mediq.moderation.dto.SuspendedAccountResponse;
import com.mediq.moderation.dto.UnsuspendedAccountResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only account management endpoints under {@code /api/v1/admin/accounts} (API-ADM-10..13, UC-ADM-009..011).
 */
@RestController
@RequestMapping("/admin/accounts")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAccountController {

	private final AdminAccountService adminAccountService;

	/** Creates the controller backed by {@link AdminAccountService}. */
	public AdminAccountController(AdminAccountService adminAccountService) {
		this.adminAccountService = adminAccountService;
	}

	/** Lists all non-deleted accounts (including {@code ADMIN}) using 1-based offset pagination (API-ADM-10). */
	@GetMapping
	public PaginationResponse<AdminAccountSummary> listAccounts(@Valid PageQuery query) {
		return adminAccountService.listAccounts(query);
	}

	/** Returns administrative details for a non-deleted account (API-ADM-11). */
	@GetMapping("/{userId}")
	public AdminAccountDetail getAccountDetail(@PathVariable UUID userId) {
		return adminAccountService.getAccountDetail(userId);
	}

	/** Suspends an {@code ACTIVE} account for 1..365 days or indefinitely ({@code "days": null}) (API-ADM-12). */
	@PostMapping("/{userId}/suspend")
	public SuspendedAccountResponse suspendAccount(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
			@Valid @RequestBody SuspendAccountRequest request, HttpServletRequest httpRequest) {
		if (!request.unknownFieldNames().isEmpty()) {
			throw AppException.validation(request.unknownFieldNames().iterator().next(), FieldErrorCode.INVALID_FORMAT);
		}
		if (!request.isDaysProvided()) {
			throw AppException.validation("days", FieldErrorCode.REQUIRED,
					"Chọn số ngày hoặc chọn vô thời hạn bằng days = null.");
		}
		return adminAccountService.suspendAccount(UUID.fromString(jwt.getSubject()), userId, request.getDays(),
				request.getReason(), httpRequest.getRemoteAddr());
	}

	/** Manually reactivates a {@code SUSPENDED} account before its expiration (API-ADM-13). */
	@PostMapping("/{userId}/unsuspend")
	public UnsuspendedAccountResponse unsuspendAccount(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
			HttpServletRequest httpRequest) {
		return adminAccountService.unsuspendAccount(UUID.fromString(jwt.getSubject()), userId,
				httpRequest.getRemoteAddr());
	}

}
