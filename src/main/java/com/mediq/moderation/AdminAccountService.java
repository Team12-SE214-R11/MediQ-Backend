package com.mediq.moderation;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.moderation.dto.AdminAccountDetail;
import com.mediq.moderation.dto.AdminAccountSummary;
import com.mediq.moderation.dto.SuspendedAccountResponse;
import com.mediq.moderation.dto.UnsuspendedAccountResponse;

/**
 * Administrative account lifecycle service backing {@code /api/v1/admin/accounts} (API-ADM-10..13, UC-ADM-009..011).
 */
public interface AdminAccountService {

	/** Lists all non-deleted accounts using 1-based offset pagination (API-ADM-10). */
	PaginationResponse<AdminAccountSummary> listAccounts(PageQuery query);

	/** Loads administrative details for a non-deleted account (API-ADM-11). */
	AdminAccountDetail getAccountDetail(UUID userId);

	/**
	 * Suspends an {@code ACTIVE} account, revokes active sessions/tokens, and records an immutable {@code SUSPEND}
	 * audit entry in the same transaction (API-ADM-12, UC-ADM-010).
	 */
	SuspendedAccountResponse suspendAccount(UUID adminId, UUID targetUserId, Integer days, String reason,
			String ipAddress);

	/**
	 * Manually reactivates a {@code SUSPENDED} account while keeping pre-suspension tokens revoked, and records an
	 * immutable {@code UNSUSPEND} audit entry in the same transaction (API-ADM-13, UC-ADM-011).
	 */
	UnsuspendedAccountResponse unsuspendAccount(UUID adminId, UUID targetUserId, String ipAddress);

}
