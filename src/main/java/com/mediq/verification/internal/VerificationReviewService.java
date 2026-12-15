package com.mediq.verification.internal;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.verification.DoctorProfileRepository;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.HistoryAction;
import com.mediq.verification.VerificationErrorCode;
import com.mediq.verification.VerificationHistoryRepository;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;
import com.mediq.verification.dto.ReviewDecision;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.VerificationHistoryEntry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Writes each decision, its account/profile changes, audit and notification in one transaction. */
@Service
@Transactional
public class VerificationReviewService {

	private final DoctorVerificationRepository requests;
	private final VerificationHistoryRepository history;
	private final DoctorProfileRepository profiles;
	private final UserAccountService accounts;
	private final AuditLogService audit;
	private final Clock clock;

	public VerificationReviewService(DoctorVerificationRepository requests, VerificationHistoryRepository history,
			DoctorProfileRepository profiles, UserAccountService accounts, AuditLogService audit, Clock clock) {
		this.requests = requests;
		this.history = history;
		this.profiles = profiles;
		this.accounts = accounts;
		this.audit = audit;
		this.clock = clock;
	}

	public ReviewDecision approve(UUID requestId, UUID adminId, String ipAddress) {
		Review review = lock(requestId, VerificationStatus.PENDING);
		if (review.applicant().status() == AccountStatus.SUSPENDED) {
			throw AppException.withDetails(VerificationErrorCode.APPLICANT_SUSPENDED,
					Map.of("applicantStatus", AccountStatus.SUSPENDED));
		}
		DoctorVerification request = review.request();
		request.approve(clock.instant().truncatedTo(ChronoUnit.MICROS));
		accounts.setDoctorVerification(request.getAccountId(), true);
		profiles.publishVerifiedDetails(requestId);
		return record(request, adminId, ipAddress, HistoryAction.APPROVED, VerificationStatus.PENDING,
				Role.VERIFIED_DOCTOR, null, null, "Đã phê duyệt hồ sơ bác sĩ.");
	}

	public ReviewDecision reject(UUID requestId, UUID adminId, String reason, String ipAddress) {
		String decisionReason = validateReason(reason);
		Review review = lock(requestId, VerificationStatus.PENDING);
		DoctorVerification request = review.request();
		request.reject(clock.instant().truncatedTo(ChronoUnit.MICROS), decisionReason);
		return record(request, adminId, ipAddress, HistoryAction.REJECTED, VerificationStatus.PENDING,
				review.applicant().role(), decisionReason, null, "Đã từ chối hồ sơ.");
	}

	public ReviewDecision revoke(UUID requestId, UUID adminId, String reason, String ipAddress) {
		String decisionReason = validateReason(reason);
		Review review = lock(requestId, VerificationStatus.APPROVED);
		DoctorVerification request = review.request();
		UUID applicantId = request.getAccountId();
		var basis = requests.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(applicantId,
				EnumSet.of(VerificationStatus.APPROVED, VerificationStatus.REVOKED));
		if (review.applicant().role() != Role.VERIFIED_DOCTOR || basis.isEmpty()
				|| !basis.get().getId().equals(requestId)) {
			throw invalidState(request);
		}

		request.revoke(clock.instant().truncatedTo(ChronoUnit.MICROS), decisionReason);
		accounts.setDoctorVerification(applicantId, false);
		UUID cancelledRequestId = requests.findByAccountIdAndTypeAndStatus(applicantId, VerificationType.UPDATE,
				VerificationStatus.PENDING).map(this::cancelPendingUpdate).orElse(null);
		return record(request, adminId, ipAddress, HistoryAction.REVOKED, VerificationStatus.APPROVED,
				Role.NORMAL_USER, decisionReason, cancelledRequestId, "Đã thu hồi xác minh bác sĩ.");
	}

	private record Review(DoctorVerification request, AccountAuthView applicant) {
	}

	private Review lock(UUID requestId, VerificationStatus expected) {
		// Submission and account deletion also lock the account first. Fetch just its ID before the lock,
		// so the persistence context cannot cache an obsolete request while waiting for another reviewer.
		UUID applicantId = requests.findApplicantId(requestId).orElseThrow(AppException::notFound);
		var applicant = accounts.lockActiveOrSuspendedById(applicantId).orElseThrow(AppException::notFound);
		var request = requests.findForUpdateById(requestId).orElseThrow(AppException::notFound);
		if (request.getStatus() != expected) {
			throw invalidState(request);
		}
		return new Review(request, applicant);
	}

	private static AppException invalidState(DoctorVerification request) {
		return AppException.withDetails(VerificationErrorCode.INVALID_VERIFICATION_STATE,
				Map.of("currentStatus", request.getStatus()));
	}

	private static String validateReason(String reason) {
		if (reason == null) {
			throw AppException.validation("reason", FieldErrorCode.REQUIRED);
		}
		String trimmed = reason.strip();
		if (trimmed.isEmpty()) {
			throw AppException.validation("reason", FieldErrorCode.BLANK);
		}
		if (trimmed.codePointCount(0, trimmed.length()) > 1000) {
			throw AppException.validation("reason", FieldErrorCode.MAX_LENGTH_EXCEEDED);
		}
		return trimmed;
	}

	private UUID cancelPendingUpdate(DoctorVerification pending) {
		pending.cancel();
		history.save(new VerificationHistoryEntry(pending.getId(), null, HistoryAction.CANCELLED,
				VerificationStatus.PENDING, VerificationStatus.CANCELLED, null));
		return pending.getId();
	}

	private ReviewDecision record(DoctorVerification request, UUID adminId, String ipAddress, HistoryAction action,
			VerificationStatus previous, Role role, String reason, UUID cancelledRequestId, String message) {
		// Saving this history entry publishes the decision to the notification listener inside this transaction.
		history.save(new VerificationHistoryEntry(request.getId(), adminId, action, previous, request.getStatus(),
				reason));
		audit.record(adminId, "VERIFICATION_" + action.name(), "DOCTOR_VERIFICATION", request.getId(),
				Map.of("fromStatus", previous.name(), "toStatus", request.getStatus().name()), ipAddress);
		return new ReviewDecision(request.getId(), request.getStatus(), role, adminId, request.getDecidedAt(),
				reason, cancelledRequestId, message);
	}
}
