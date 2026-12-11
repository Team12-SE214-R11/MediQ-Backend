package com.mediq.verification.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.FieldErrorItem;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.common.storage.ImageVariantProcessor;
import com.mediq.common.storage.ImageVariantProcessor.ProcessedImage;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.AuthorLookup;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.HistoryAction;
import com.mediq.verification.LicenseFileRepository;
import com.mediq.verification.LicenseStorage;
import com.mediq.verification.VerificationErrorCode;
import com.mediq.verification.VerificationHistoryRepository;
import com.mediq.verification.VerificationService;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;
import com.mediq.verification.dto.LicenseFileView;
import com.mediq.verification.dto.OwnVerificationRequest;
import com.mediq.verification.dto.OwnVerificationStatus;
import com.mediq.verification.dto.SubmissionResult;
import com.mediq.verification.dto.UploadedFile;
import com.mediq.verification.dto.VerificationHistoryItem;
import com.mediq.verification.dto.VerificationSubmission;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.LicenseFile;
import com.mediq.verification.entity.VerificationHistoryEntry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class VerificationServiceImpl implements VerificationService {

	static final int MAX_FILES = 5;
	static final String SUBMITTED_MESSAGE = "Hồ sơ đã được gửi và đang chờ duyệt.";
	/** Name of the partial unique index that allows one PENDING request per account. */
	private static final String PENDING_INDEX = "uq_doctor_verifications_account_pending";
	private static final Set<HistoryAction> ADMIN_ACTIONS = EnumSet.of(HistoryAction.APPROVED,
			HistoryAction.REJECTED, HistoryAction.REVOKED, HistoryAction.REOPENED);

	private final DoctorVerificationRepository verifications;
	private final LicenseFileRepository licenseFiles;
	private final VerificationHistoryRepository history;
	private final LicenseStorage storage;
	private final UserAccountService userAccounts;
	private final AuthorLookup authorLookup;
	private final TransactionOperations transactions;
	private final Clock clock;
	private final String consentVersion;

	public VerificationServiceImpl(DoctorVerificationRepository verifications, LicenseFileRepository licenseFiles,
			VerificationHistoryRepository history, LicenseStorage storage, UserAccountService userAccounts,
			AuthorLookup authorLookup, TransactionOperations transactions, Clock clock,
			@Value("${mediq.verification.consent-version:v1.0}") String consentVersion) {
		this.verifications = verifications;
		this.licenseFiles = licenseFiles;
		this.history = history;
		this.storage = storage;
		this.userAccounts = userAccounts;
		this.authorLookup = authorLookup;
		this.transactions = transactions;
		this.clock = clock;
		this.consentVersion = consentVersion;
	}

	/**
	 * Not {@code @Transactional}: files go to the object store, which must not happen inside a database transaction
	 * (code_conventions 4). Order: validate everything, check the lifecycle, upload, write the rows in one transaction,
	 * and delete the uploads again if that transaction fails (NFR-10.6).
	 */
	@Override
	public SubmissionResult submit(UUID accountId, VerificationType type, VerificationSubmission submission) {
		List<FieldErrorItem> errors = new ArrayList<>();
		validateFields(submission, errors);
		List<ValidFile> files = validateFiles(submission.certificateFiles(), errors);
		if (!errors.isEmpty()) {
			throw AppException.validation(errors);
		}

		// Fails fast, before any upload; checked again inside the write transaction.
		transactions.executeWithoutResult(status -> requireEligible(accountId, type));

		List<String> uploadedKeys = new ArrayList<>();
		try {
			for (ValidFile file : files) {
				storage.put(file.key(), file.image().original(), file.image().type().contentType());
				uploadedKeys.add(file.key());
			}
			return transactions.execute(status -> persist(accountId, type, submission, files));
		}
		catch (DataIntegrityViolationException ex) {
			storage.deleteQuietly(uploadedKeys);
			if (isPendingConflict(ex)) {
				throw new AppException(VerificationErrorCode.VERIFICATION_ALREADY_PENDING);
			}
			throw ex;
		}
		catch (RuntimeException ex) {
			storage.deleteQuietly(uploadedKeys);
			throw ex;
		}
	}

	@Override
	@Transactional(readOnly = true)
	public OwnVerificationStatus getOwnStatus(UUID accountId) {
		boolean hasPending = verifications.existsByAccountIdAndStatus(accountId, VerificationStatus.PENDING);
		OwnVerificationRequest latest = verifications.findFirstByAccountIdOrderBySubmittedAtDescIdDesc(accountId)
			.map(this::toOwnRequest)
			.orElse(null);
		return new OwnVerificationStatus(hasPending, latest);
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<VerificationHistoryItem> getHistory(UUID callerId, Role callerRole, UUID accountId,
			PageQuery query) {
		UUID target = accountId == null ? callerId : accountId;
		boolean other = !target.equals(callerId);
		// Ownership is decided before any query runs (API-DV-05).
		if (other && callerRole != Role.ADMIN) {
			throw AppException.notOwner();
		}

		Page<VerificationHistoryEntry> page = history.findByAccountId(target,
				query.toPageable(Sort.by(Sort.Direction.DESC, "occurredAt").and(Sort.by(Sort.Direction.DESC, "id"))));
		if (other && page.getTotalElements() == 0 && userAccounts.findActiveOrSuspendedById(target).isEmpty()) {
			throw AppException.notFound();
		}

		Set<UUID> reviewerIds = new HashSet<>();
		for (VerificationHistoryEntry entry : page.getContent()) {
			if (ADMIN_ACTIONS.contains(entry.getAction()) && entry.getActorId() != null) {
				reviewerIds.add(entry.getActorId());
			}
		}
		Map<UUID, AuthorSummary> reviewers = authorLookup.findAuthors(reviewerIds);
		return PaginationResponse.from(page,
				entry -> new VerificationHistoryItem(entry.getId(), entry.getVerificationId(), entry.getAction(),
						entry.getFromStatus(), entry.getToStatus(), entry.getOccurredAt(),
						ADMIN_ACTIONS.contains(entry.getAction()) ? reviewers.get(entry.getActorId()) : null,
						entry.getReason()));
	}

	private SubmissionResult persist(UUID accountId, VerificationType type, VerificationSubmission submission,
			List<ValidFile> files) {
		requireEligible(accountId, type);
		Instant now = Instant.now(clock);
		DoctorVerification verification = verifications.saveAndFlush(new DoctorVerification(accountId, type,
				submission.licenseNumber(), submission.specialty(), submission.professionalTitle(),
				submission.workplace(), submission.practiceStartYear().shortValue(), now, consentVersion));
		for (ValidFile file : files) {
			licenseFiles.save(new LicenseFile(verification.getId(), file.key(), file.filename(),
					file.image().type().contentType(), file.image().original().length));
		}
		// The first event of every request: no previous status, and no notification (UC-DV-001).
		history.save(new VerificationHistoryEntry(verification.getId(), accountId, HistoryAction.SUBMITTED, null,
				VerificationStatus.PENDING, null));
		return new SubmissionResult(verification.getId(), type, VerificationStatus.PENDING,
				verification.getSubmittedAt(), verification.getConsentedAt(), verification.getConsentVersion(),
				SUBMITTED_MESSAGE);
	}

	/**
	 * The role and status come from the account row, not the token, so a change since login applies at once. Which
	 * 409 applies is decided by the history of the account (BR-30..32).
	 */
	private void requireEligible(UUID accountId, VerificationType type) {
		Role requiredRole = type == VerificationType.UPDATE ? Role.VERIFIED_DOCTOR : Role.NORMAL_USER;
		boolean allowed = userAccounts.findActiveOrSuspendedById(accountId)
			.filter(account -> account.status() == AccountStatus.ACTIVE && account.role() == requiredRole)
			.isPresent();
		if (!allowed) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
		if (verifications.existsByAccountIdAndStatus(accountId, VerificationStatus.PENDING)) {
			throw new AppException(VerificationErrorCode.VERIFICATION_ALREADY_PENDING);
		}
		switch (type) {
			case NEW -> {
				if (verifications.existsByAccountId(accountId)) {
					throw new AppException(VerificationErrorCode.VERIFICATION_ALREADY_SUBMITTED);
				}
			}
			case RESUBMISSION -> {
				if (!verifications.existsByAccountIdAndStatusIn(accountId,
						EnumSet.of(VerificationStatus.REJECTED, VerificationStatus.REVOKED))) {
					throw new AppException(VerificationErrorCode.RESUBMISSION_NOT_ALLOWED);
				}
			}
			case UPDATE -> {
			}
		}
	}

	private void validateFields(VerificationSubmission s, List<FieldErrorItem> errors) {
		requireText("licenseNumber", s.licenseNumber(), 50, errors);
		requireText("specialty", s.specialty(), 100, errors);
		requireText("professionalTitle", s.professionalTitle(), 100, errors);
		requireText("workplace", s.workplace(), 200, errors);
		if (s.practiceStartYear() == null) {
			errors.add(FieldErrorItem.of("practiceStartYear", FieldErrorCode.REQUIRED));
		}
		else if (s.practiceStartYear() < 1900 || s.practiceStartYear() > Year.now(clock.withZone(ZoneOffset.UTC)).getValue()) {
			// NFR-06.4: never later than the current year; the database trigger repeats this check.
			errors.add(FieldErrorItem.of("practiceStartYear", FieldErrorCode.OUT_OF_RANGE));
		}
		if (s.consentAccepted() == null) {
			errors.add(FieldErrorItem.of("consentAccepted", FieldErrorCode.REQUIRED));
		}
		else if (!s.consentAccepted()) {
			// FR-03 / BR-31: the consent is mandatory at every submission, so false is refused like a missing box.
			errors.add(FieldErrorItem.of("consentAccepted", FieldErrorCode.INVALID_FORMAT));
		}
	}

	private static void requireText(String field, String value, int max, List<FieldErrorItem> errors) {
		if (value == null) {
			errors.add(FieldErrorItem.of(field, FieldErrorCode.REQUIRED));
		}
		else if (value.isBlank()) {
			errors.add(FieldErrorItem.of(field, FieldErrorCode.BLANK));
		}
		else if (value.length() > max) {
			errors.add(FieldErrorItem.of(field, FieldErrorCode.MAX_LENGTH_EXCEEDED));
		}
	}

	/** Checks count, size and magic bytes of every file; an animated GIF or a renamed file is refused (UC-DV-001). */
	private List<ValidFile> validateFiles(List<UploadedFile> uploaded, List<FieldErrorItem> errors) {
		List<ValidFile> valid = new ArrayList<>();
		if (uploaded == null || uploaded.isEmpty()) {
			errors.add(FieldErrorItem.of("certificateFiles", FieldErrorCode.REQUIRED));
			return valid;
		}
		if (uploaded.size() > MAX_FILES) {
			errors.add(FieldErrorItem.of("certificateFiles", FieldErrorCode.TOO_MANY_ITEMS));
			return valid;
		}
		for (int i = 0; i < uploaded.size(); i++) {
			UploadedFile file = uploaded.get(i);
			String field = "certificateFiles[" + i + "]";
			try {
				ProcessedImage image = ImageVariantProcessor.processOriginalOnly(file.content());
				String key = "licenses/" + UUID.randomUUID() + "." + image.type().extension();
				valid.add(new ValidFile(key, file.filename(), image));
			}
			catch (AppException ex) {
				FieldErrorCode code = ex.getErrors() == null || ex.getErrors().isEmpty() ? FieldErrorCode.INVALID_FORMAT
						: ex.getErrors().get(0).code();
				errors.add(FieldErrorItem.of(field, code));
			}
		}
		return valid;
	}

	private OwnVerificationRequest toOwnRequest(DoctorVerification v) {
		boolean identityPurged = v.getIdentityPurgedAt() != null;
		List<LicenseFileView> files = licenseFiles.findByVerificationIdOrderByUploadedAtAscIdAsc(v.getId())
			.stream()
			.map(file -> new LicenseFileView(file.getId(),
					identityPurged || file.getPurgedAt() != null ? null : file.getOriginalFilename(),
					file.getMimeType(), file.getSizeBytes(), file.getUploadedAt(), file.getPurgedAt(), null, null))
			.toList();
		return new OwnVerificationRequest(v.getId(), v.getType(), v.getStatus(), mask(v.getLicenseNumber()),
				v.getSpecialty(), v.getSubmittedAt(), v.getDecidedAt(), v.getRejectionReason(),
				v.getRevocationReason(), v.getLicenseFilesPurgeAt(), files);
	}

	/** Keeps at most the last four characters; a number of four or fewer is hidden entirely. */
	public static String mask(String licenseNumber) {
		if (licenseNumber == null) {
			return null;
		}
		int visible = licenseNumber.length() > 4 ? 4 : 0;
		return "*".repeat(licenseNumber.length() - visible) + licenseNumber.substring(licenseNumber.length() - visible);
	}

	private static boolean isPendingConflict(DataIntegrityViolationException ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause.getMessage() != null && cause.getMessage().contains(PENDING_INDEX)) {
				return true;
			}
		}
		return false;
	}

	private record ValidFile(String key, String filename, ProcessedImage image) {
	}

}
