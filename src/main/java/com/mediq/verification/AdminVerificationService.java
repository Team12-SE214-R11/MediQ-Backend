package com.mediq.verification;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.verification.dto.AdminVerificationDetail;
import com.mediq.verification.dto.AdminVerificationItem;
import com.mediq.verification.dto.ReopenResult;
import com.mediq.verification.dto.ReviewDecision;

/**
 * Admin side of doctor verification (API-DV-06..10, 12). Every decision is one transaction: status, role, profile,
 * history, audit log and notification commit or roll back together.
 *
 * <p>All methods taking a request id throw 404 {@code NOT_FOUND} for an unknown one, and the decisions throw 409
 * {@code INVALID_VERIFICATION_STATE} (with {@code details.currentStatus}) when the request is not in the required
 * state.
 */
public interface AdminVerificationService {

	PaginationResponse<AdminVerificationItem> list(VerificationStatus status, VerificationType type, PageQuery query);

	AdminVerificationDetail get(UUID adminId, UUID requestId);

	/** PENDING to APPROVED. 409 {@code APPLICANT_SUSPENDED} while the applicant is suspended. */
	ReviewDecision approve(UUID adminId, UUID requestId, String ipAddress);

	/** PENDING to REJECTED. The role does not change. */
	ReviewDecision reject(UUID adminId, UUID requestId, String reason, String ipAddress);

	/** The approved request behind the current profile to REVOKED; a pending request is cancelled with it. */
	ReviewDecision revoke(UUID adminId, UUID requestId, String reason, String ipAddress);

	/** REJECTED to PENDING. 409 {@code CERTIFICATE_PURGED} or {@code VERIFICATION_ALREADY_PENDING}. */
	ReopenResult reopen(UUID adminId, UUID requestId, String ipAddress);

}
