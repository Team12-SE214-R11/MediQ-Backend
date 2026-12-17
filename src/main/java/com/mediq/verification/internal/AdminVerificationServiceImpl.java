package com.mediq.verification.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.AuthorLookup;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.verification.AdminVerificationService;
import com.mediq.verification.DoctorProfileRepository;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.HistoryAction;
import com.mediq.verification.VerificationErrorCode;
import com.mediq.verification.VerificationHistoryRepository;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;
import com.mediq.verification.dto.AdminApplicant;
import com.mediq.verification.dto.AdminVerificationDetail;
import com.mediq.verification.dto.AdminVerificationItem;
import com.mediq.verification.dto.ReopenResult;
import com.mediq.verification.dto.ReviewDecision;
import com.mediq.verification.entity.DoctorProfile;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.VerificationHistoryEntry;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lock order of every decision: the applicant's account, then the request, then the profile. Account deletion and
 * the applicant's own submission take the account first too.
 */
@Service
public class AdminVerificationServiceImpl implements AdminVerificationService {

	private static final String AUDIT_TARGET = "DOCTOR_VERIFICATION";

	private static final Set<HistoryAction> DECISIONS = EnumSet.of(HistoryAction.APPROVED, HistoryAction.REJECTED,
			HistoryAction.REVOKED);

	private final DoctorVerificationRepository verifications;

	private final VerificationHistoryRepository history;

	private final DoctorProfileRepository profiles;

	private final UserAccountService userAccounts;

	private final AuthorLookup authorLookup;

	private final AuditLogService auditLog;

	private final LicenseFileViews fileViews;

	private final Clock clock;

	public AdminVerificationServiceImpl(DoctorVerificationRepository verifications,
			VerificationHistoryRepository history, DoctorProfileRepository profiles, UserAccountService userAccounts,
			AuthorLookup authorLookup, AuditLogService auditLog,
			LicenseFileViews fileViews, Clock clock) {
		this.verifications = verifications;
		this.history = history;
		this.profiles = profiles;
		this.userAccounts = userAccounts;
		this.authorLookup = authorLookup;
		this.auditLog = auditLog;
		this.fileViews = fileViews;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<AdminVerificationItem> list(VerificationStatus status, VerificationType type,
			PageQuery query) {
		var pageable = query
			.toPageable(Sort.by(Sort.Direction.DESC, "submittedAt").and(Sort.by(Sort.Direction.DESC, "id")));
		Page<DoctorVerification> page = type == null ? verifications.findByStatus(status, pageable)
				: verifications.findByStatusAndType(status, type, pageable);
		Map<UUID, AuthorSummary> applicants = authorLookup.findAuthors(
				page.getContent().stream().map(DoctorVerification::getAccountId).collect(Collectors.toSet()));
		return PaginationResponse.from(page,
				v -> new AdminVerificationItem(v.getId(), v.getType(), v.getStatus(),
						VerificationServiceImpl.mask(v.getLicenseNumber()), v.getSpecialty(), v.getSubmittedAt(),
						v.getDecidedAt(), v.getRejectionReason(), v.getRevocationReason(),
						v.getLicenseFilesPurgeAt(), applicants.get(v.getAccountId())));
	}

	@Override
	@Transactional(readOnly = true)
	public AdminVerificationDetail get(UUID adminId, UUID requestId) {
		DoctorVerification v = verifications.findById(requestId).orElseThrow(AppException::notFound);
		UUID reviewerId = history
			.findFirstByVerificationIdAndActionInOrderByOccurredAtDescIdDesc(requestId, DECISIONS)
			.map(VerificationHistoryEntry::getActorId)
			.orElse(null);
		Set<UUID> ids = reviewerId == null ? Set.of(v.getAccountId()) : Set.of(v.getAccountId(), reviewerId);
		Map<UUID, AuthorSummary> authors = authorLookup.findAuthors(ids);
		AuthorSummary author = authors.get(v.getAccountId());
		Optional<AccountAuthView> account = userAccounts.findActiveOrSuspendedById(v.getAccountId());
		AdminApplicant applicant = new AdminApplicant(author.id(), author.username(), author.displayName(),
				author.avatarUrl(), author.verifiedDoctor(), account.map(AccountAuthView::email).orElse(null),
				account.map(AccountAuthView::role).orElse(Role.NORMAL_USER),
				account.map(AccountAuthView::status).orElse(AccountStatus.DELETED));
		return new AdminVerificationDetail(v.getId(), v.getType(), v.getStatus(),
				VerificationServiceImpl.mask(v.getLicenseNumber()), v.getSpecialty(), v.getSubmittedAt(),
				v.getDecidedAt(), v.getRejectionReason(), v.getRevocationReason(), v.getLicenseFilesPurgeAt(),
				applicant, v.getLicenseNumber(), v.getProfessionalTitle(), v.getWorkplace(), v.getPracticeStartYear(),
				v.getConsentedAt(), v.getConsentVersion(), reviewerId == null ? null : authors.get(reviewerId),
				fileViews.of(v, adminId));
	}

	@Override
	@Transactional
	public ReviewDecision approve(UUID adminId, UUID requestId, String ipAddress) {
		Locked locked = lock(requestId);
		DoctorVerification v = locked.request();
		requireStatus(v, VerificationStatus.PENDING);
		// A deleted account has no PENDING request left, so the applicant exists here.
		AccountAuthView applicant = locked.applicant().orElseThrow(AppException::notFound);
		if (applicant.status() == AccountStatus.SUSPENDED) {
			throw AppException.withDetails(VerificationErrorCode.APPLICANT_SUSPENDED,
					Map.of("applicantStatus", AccountStatus.SUSPENDED.name()));
		}
		Instant now = now();
		v.approve(now);
		userAccounts.changeDoctorRole(v.getAccountId(), Role.VERIFIED_DOCTOR);
		saveProfile(v);
		VerificationHistoryEntry entry = record(v, adminId, ipAddress, HistoryAction.APPROVED, VerificationStatus.PENDING,
				null);
		return new ReviewDecision(v.getId(), v.getStatus(), Role.VERIFIED_DOCTOR, adminId, now, null, null,
				"Đã phê duyệt hồ sơ bác sĩ.");
	}

	@Override
	@Transactional
	public ReviewDecision reject(UUID adminId, UUID requestId, String reason, String ipAddress) {
		Locked locked = lock(requestId);
		DoctorVerification v = locked.request();
		requireStatus(v, VerificationStatus.PENDING);
		Role role = locked.applicant().orElseThrow(AppException::notFound).role();
		Instant now = now();
		v.reject(reason, now);
		VerificationHistoryEntry entry = record(v, adminId, ipAddress, HistoryAction.REJECTED, VerificationStatus.PENDING,
				reason);
		return new ReviewDecision(v.getId(), v.getStatus(), role, adminId, now, reason, null, "Đã từ chối hồ sơ.");
	}

	@Override
	@Transactional
	public ReviewDecision revoke(UUID adminId, UUID requestId, String reason, String ipAddress) {
		Locked locked = lock(requestId);
		DoctorVerification v = locked.request();
		requireStatus(v, VerificationStatus.APPROVED);
		// Only the newest approval, the one the profile rests on, can be revoked, and only while the role is held.
		boolean current = verifications
			.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(v.getAccountId(),
					EnumSet.of(VerificationStatus.APPROVED, VerificationStatus.REVOKED))
			.filter(basis -> basis.getId().equals(v.getId()))
			.isPresent();
		boolean doctor = locked.applicant().filter(a -> a.role() == Role.VERIFIED_DOCTOR).isPresent();
		if (!current || !doctor) {
			throw invalidState(v);
		}
		Instant now = now();
		v.revoke(reason, now);
		userAccounts.changeDoctorRole(v.getAccountId(), Role.NORMAL_USER);
		VerificationHistoryEntry entry = record(v, adminId, ipAddress, HistoryAction.REVOKED, VerificationStatus.APPROVED,
				reason);
		UUID cancelled = verifications.findByAccountIdAndStatus(v.getAccountId(), VerificationStatus.PENDING)
			.map(pending -> {
				pending.cancel();
				// The system cancels, so the event has no actor.
				history.save(new VerificationHistoryEntry(pending.getId(), null, HistoryAction.CANCELLED,
						VerificationStatus.PENDING, VerificationStatus.CANCELLED, "VERIFICATION_REVOKED"));
				return pending.getId();
			})
			.orElse(null);
		return new ReviewDecision(v.getId(), v.getStatus(), Role.NORMAL_USER, adminId, now, reason, cancelled,
				"Đã thu hồi xác minh bác sĩ.");
	}

	@Override
	@Transactional
	public ReopenResult reopen(UUID adminId, UUID requestId, String ipAddress) {
		Locked locked = lock(requestId);
		DoctorVerification v = locked.request();
		requireStatus(v, VerificationStatus.REJECTED);
		if (evidencePurged(v)) {
			throw new AppException(VerificationErrorCode.CERTIFICATE_PURGED);
		}
		if (verifications.existsByAccountIdAndStatus(v.getAccountId(), VerificationStatus.PENDING)) {
			throw new AppException(VerificationErrorCode.VERIFICATION_ALREADY_PENDING);
		}
		v.reopen();
		VerificationHistoryEntry entry = record(v, adminId, ipAddress, HistoryAction.REOPENED, VerificationStatus.REJECTED,
				null);
		return new ReopenResult(v.getId(), v.getStatus(), entry.getOccurredAt(), adminId,
				"Đã mở lại hồ sơ để xét duyệt.");
	}

	/** The database trigger {@code trg_doctor_verifications_check_reopen} repeats this check. */
	private boolean evidencePurged(DoctorVerification v) {
		return v.getIdentityPurgedAt() != null || v.getLicenseFilesPurgeStartedAt() != null
				|| v.getLicenseFilesPurgeAt() != null && !v.getLicenseFilesPurgeAt().isAfter(clock.instant())
				|| fileViews.anyPurged(v.getId());
	}

	private Locked lock(UUID requestId) {
		UUID accountId = verifications.findAccountIdById(requestId).orElseThrow(AppException::notFound);
		Optional<AccountAuthView> applicant = userAccounts.lockActiveOrSuspendedById(accountId);
		DoctorVerification request = verifications.lockById(requestId).orElseThrow(AppException::notFound);
		return new Locked(applicant, request);
	}

	private void saveProfile(DoctorVerification v) {
		Optional<DoctorProfile> existing = profiles.lockByAccountId(v.getAccountId());
		if (existing.isPresent()) {
			existing.get()
				.refresh(v.getLicenseNumber(), v.getSpecialty(), v.getProfessionalTitle(), v.getWorkplace(),
						v.getPracticeStartYear());
		}
		else {
			profiles.save(new DoctorProfile(v.getAccountId(), v.getLicenseNumber(), v.getSpecialty(),
					v.getProfessionalTitle(), v.getWorkplace(), v.getPracticeStartYear()));
		}
	}

	/**
	 * One history event plus one audit row; the audit metadata holds ids only (BR-23). Saving an approval, rejection
	 * or revocation publishes {@code DecisionRecorded}, which {@code VerificationNotificationListener} turns into
	 * the applicant's notification inside this transaction.
	 */
	private VerificationHistoryEntry record(DoctorVerification v, UUID adminId, String ipAddress, HistoryAction action,
			VerificationStatus from, String reason) {
		VerificationHistoryEntry entry = history.saveAndFlush(
				new VerificationHistoryEntry(v.getId(), adminId, action, from, v.getStatus(), reason));
		auditLog.record(adminId, "VERIFICATION_" + action.name(), AUDIT_TARGET, v.getId(),
				Map.of("applicantId", v.getAccountId().toString()), ipAddress);
		return entry;
	}

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private static void requireStatus(DoctorVerification v, VerificationStatus required) {
		if (v.getStatus() != required) {
			throw invalidState(v);
		}
	}

	private static AppException invalidState(DoctorVerification v) {
		return AppException.withDetails(VerificationErrorCode.INVALID_VERIFICATION_STATE,
				Map.of("currentStatus", v.getStatus().name()));
	}

	private record Locked(Optional<AccountAuthView> applicant, DoctorVerification request) {
	}

}
