package com.mediq.verification;

import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.security.Role;
import com.mediq.verification.dto.OwnVerificationStatus;
import com.mediq.verification.dto.SubmissionResult;
import com.mediq.verification.dto.VerificationHistoryItem;
import com.mediq.verification.dto.VerificationSubmission;

/** User side of doctor verification (UC-DV-001..004): submit, resubmit, update, and read own status and history. */
public interface VerificationService {

	/**
	 * Files a {@code PENDING} request of the given kind (API-DV-01..03). Everything is validated before any file is
	 * stored; if the database step fails the uploaded files are removed again.
	 *
	 * @throws com.mediq.common.api.AppException 403 {@code ROLE_NOT_ALLOWED}, 409 {@code VERIFICATION_ALREADY_PENDING},
	 *         {@code VERIFICATION_ALREADY_SUBMITTED} or {@code RESUBMISSION_NOT_ALLOWED}, 422 on invalid input
	 */
	SubmissionResult submit(UUID accountId, VerificationType type, VerificationSubmission submission);

	/** API-DV-04. */
	OwnVerificationStatus getOwnStatus(UUID accountId);

	/**
	 * API-DV-05. Members see only their own history; an Admin may name another account in {@code accountId}.
	 *
	 * @throws com.mediq.common.api.AppException 403 {@code NOT_OWNER} when a member names another account
	 */
	PaginationResponse<VerificationHistoryItem> getHistory(UUID callerId, Role callerRole, UUID accountId,
			PageQuery query);

}
