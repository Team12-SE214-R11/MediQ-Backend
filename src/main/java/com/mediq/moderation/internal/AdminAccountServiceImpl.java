package com.mediq.moderation.internal;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.moderation.AdminAccountService;
import com.mediq.moderation.ModerationErrorCode;
import com.mediq.moderation.dto.AdminAccountDetail;
import com.mediq.moderation.dto.AdminAccountSummary;
import com.mediq.moderation.dto.SuspendedAccountResponse;
import com.mediq.moderation.dto.UnsuspendedAccountResponse;
import com.mediq.user.AccountStateConflictException;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AdminAccountDetailView;
import com.mediq.user.UserAccountService.AdminAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link AdminAccountService} coordinating {@link UserAccountService} and
 * {@link AuditLogService} within a single database transaction.
 */
@Service
public class AdminAccountServiceImpl implements AdminAccountService {

	private static final String TARGET_TYPE_ACCOUNT = "ACCOUNT";
	private static final String ACTION_SUSPEND = "SUSPEND";
	private static final String ACTION_UNSUSPEND = "UNSUSPEND";

	private final UserAccountService userAccountService;
	private final AuditLogService auditLogService;

	/** Creates the service with user account lifecycle and audit log collaborators. */
	public AdminAccountServiceImpl(UserAccountService userAccountService, AuditLogService auditLogService) {
		this.userAccountService = userAccountService;
		this.auditLogService = auditLogService;
	}

	/** Lists all non-deleted accounts without writing an audit entry (UC-ADM-009). */
	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<AdminAccountSummary> listAccounts(PageQuery query) {
		PaginationResponse<AdminAccountView> page = userAccountService.listAdminAccounts(query);
		return new PaginationResponse<>(
				page.items()
					.stream()
					.map(item -> new AdminAccountSummary(item.id(), item.displayName(), item.username(), item.role(),
							item.status()))
					.toList(),
				page.page(), page.size(), page.totalItems(), page.totalPages());
	}

	/** Loads administrative details for a non-deleted account, or throws 404 {@code NOT_FOUND} (UC-ADM-009). */
	@Override
	@Transactional(readOnly = true)
	public AdminAccountDetail getAccountDetail(UUID userId) {
		AdminAccountDetailView view = userAccountService.findAdminAccountDetail(userId)
			.orElseThrow(AppException::notFound);
		return new AdminAccountDetail(view.id(), view.displayName(), view.username(), view.role(), view.status(),
				view.email(), view.createdAt(), view.suspendedUntil(), view.suspensionReason());
	}

	/**
	 * Suspends {@code targetUserId} unless it equals {@code adminId} (BR-02), translates state conflicts to 409, and
	 * records a {@code SUSPEND} audit entry in the same transaction (UC-ADM-010, NFR-07.1).
	 */
	@Override
	@Transactional
	public SuspendedAccountResponse suspendAccount(UUID adminId, UUID targetUserId, Integer days, String reason,
			String ipAddress) {
		if (adminId.equals(targetUserId)) {
			throw new AppException(ModerationErrorCode.CANNOT_SUSPEND_SELF);
		}
		String normalizedReason = (reason == null || reason.isBlank()) ? null : reason.strip();
		Instant suspendedUntil;
		try {
			suspendedUntil = userAccountService.suspendActiveAccount(targetUserId, days, normalizedReason);
		}
		catch (AccountStateConflictException ex) {
			throw new AppException(ModerationErrorCode.ACCOUNT_ALREADY_SUSPENDED);
		}

		Map<String, Object> metadata = new LinkedHashMap<>();
		metadata.put("days", days);
		metadata.put("suspendedUntil", suspendedUntil == null ? null : suspendedUntil.toString());
		metadata.put("reason", normalizedReason);
		auditLogService.record(adminId, ACTION_SUSPEND, TARGET_TYPE_ACCOUNT, targetUserId, metadata, ipAddress);

		return new SuspendedAccountResponse(targetUserId, AccountStatus.SUSPENDED, suspendedUntil);
	}

	/**
	 * Reactivates a {@code SUSPENDED} account and records an {@code UNSUSPEND} audit entry in the same transaction
	 * (UC-ADM-011, NFR-07.1).
	 */
	@Override
	@Transactional
	public UnsuspendedAccountResponse unsuspendAccount(UUID adminId, UUID targetUserId, String ipAddress) {
		try {
			userAccountService.unsuspendAccount(targetUserId);
		}
		catch (AccountStateConflictException ex) {
			throw new AppException(ModerationErrorCode.ACCOUNT_NOT_SUSPENDED);
		}
		auditLogService.record(adminId, ACTION_UNSUSPEND, TARGET_TYPE_ACCOUNT, targetUserId, null, ipAddress);
		return new UnsuspendedAccountResponse(targetUserId, AccountStatus.ACTIVE, null);
	}

}
