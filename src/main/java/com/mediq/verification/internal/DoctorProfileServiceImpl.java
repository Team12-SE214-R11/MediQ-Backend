package com.mediq.verification.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.audit.AuditEntry;
import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.content.AuthorArticleCountLookup;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserProfileService;
import com.mediq.user.dto.PublicProfile;
import com.mediq.verification.DoctorProfileRepository;
import com.mediq.verification.DoctorProfileService;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.VerificationErrorCode;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;
import com.mediq.verification.dto.DoctorProfileView;
import com.mediq.verification.dto.VisibilityResponse;
import com.mediq.verification.entity.DoctorProfile;
import com.mediq.verification.entity.DoctorVerification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DoctorProfileServiceImpl implements DoctorProfileService {

	/** Audit action and target of a re-consent receipt (DV-DEC-01). The actor is the owner of the profile. */
	static final String RECEIPT_ACTION = "DOCTOR_PROFILE_VISIBILITY_CHANGED";

	static final String RECEIPT_TARGET = "DOCTOR_PROFILE";

	static final String REVOKED_LABEL = "Không còn được xác minh";

	/** How many of the newest receipts are read while looking for a valid one; a broken row is skipped. */
	private static final int RECEIPT_SCAN_LIMIT = 20;

	private static final int CONSENT_VERSION_MAX = 20;

	private static final Logger log = LoggerFactory.getLogger(DoctorProfileServiceImpl.class);

	private static final EnumSet<VerificationStatus> BASIS = EnumSet.of(VerificationStatus.APPROVED,
			VerificationStatus.REVOKED);

	private final DoctorProfileRepository profiles;

	private final DoctorVerificationRepository verifications;

	private final UserAccountService userAccounts;

	private final UserProfileService userProfiles;

	private final AuthorArticleCountLookup articleCounts;

	private final AuditLogService auditLog;

	private final Clock clock;

	private final String consentVersion;

	public DoctorProfileServiceImpl(DoctorProfileRepository profiles, DoctorVerificationRepository verifications,
			UserAccountService userAccounts, UserProfileService userProfiles, AuthorArticleCountLookup articleCounts,
			AuditLogService auditLog, Clock clock,
			@Value("${mediq.verification.consent-version:v1.0}") String consentVersion) {
		this.profiles = profiles;
		this.verifications = verifications;
		this.userAccounts = userAccounts;
		this.userProfiles = userProfiles;
		this.articleCounts = articleCounts;
		this.auditLog = auditLog;
		this.clock = clock;
		this.consentVersion = consentVersion;
	}

	@Override
	@Transactional
	public VisibilityResponse setHidden(UUID accountId, boolean hidden, Boolean consentAccepted) {
		// The role comes from the account row, not the token: a doctor revoked a moment ago may still hold one.
		Role role = userAccounts.findActiveOrSuspendedById(accountId)
			.filter(account -> account.status() == AccountStatus.ACTIVE)
			.map(account -> account.role())
			.filter(r -> r == Role.VERIFIED_DOCTOR || r == Role.NORMAL_USER)
			.orElseThrow(() -> new AppException(CommonErrorCode.ROLE_NOT_ALLOWED));
		Optional<DoctorProfile> found = profiles.lockByAccountId(accountId);
		if (found.isEmpty()) {
			// A NORMAL_USER owns a profile only after a revoked approval; without one the call is not theirs to make.
			throw role == Role.VERIFIED_DOCTOR ? AppException.notFound()
					: new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
		DoctorProfile profile = found.get();
		// Checked before anything is written: a profile without an approved request is a broken invariant, not a 500.
		DoctorVerification basis = verifications
			.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(accountId, BASIS)
			.orElse(null);
		if (basis == null) {
			log.error("Doctor profile {} of account {} has no approved or revoked verification request",
					profile.getId(), accountId);
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}

		Consent inForce = consentInForce(accountId, profile, basis);
		if (profile.isHidden() == hidden) {
			return new VisibilityResponse(profile.isHidden(), inForce.version(), inForce.at());
		}
		if (!hidden && !inForce.version().equals(consentVersion)) {
			if (!Boolean.TRUE.equals(consentAccepted)) {
				throw AppException.withDetails(VerificationErrorCode.CONSENT_REQUIRED,
						Map.of("consentVersion", consentVersion));
			}
			// The server, not the client, says when and to which version the owner consented.
			Instant now = Instant.now(clock);
			auditLog.record(accountId, RECEIPT_ACTION, RECEIPT_TARGET, profile.getId(),
					Map.of("hidden", false, "consentVersion", consentVersion, "consentedAt", now.toString(),
							"verificationId", basis.getId().toString()));
			inForce = new Consent(consentVersion, now);
		}
		profile.setHidden(hidden);
		profiles.saveAndFlush(profile);
		return new VisibilityResponse(hidden, inForce.version(), inForce.at());
	}

	@Override
	@Transactional(readOnly = true)
	public DoctorProfileView getProfile(UUID viewerId, Role viewerRole, UUID userId) {
		// 404 for a missing, deleted or ADMIN account.
		PublicProfile user = userProfiles.getPublicProfile(userId);
		DoctorProfile profile = visibleProfile(viewerId, viewerRole, userId);
		boolean owner = viewerId.equals(userId);
		// What the Admin approved last; a newer UPDATE that is still pending never replaces it.
		DoctorVerification basis = approvedBasis(userId);
		boolean revoked = basis.getStatus() == VerificationStatus.REVOKED;
		int years = Math.max(0, Year.now(clock.withZone(ZoneOffset.UTC)).getValue() - profile.getPracticeStartYear());
		Boolean pendingUpdate = owner ? verifications.existsByAccountIdAndTypeAndStatus(userId,
				VerificationType.UPDATE, VerificationStatus.PENDING) : null;
		AuthorSummary author = new AuthorSummary(user.id(), user.username(), user.displayName(), user.avatarUrl(),
				user.verifiedDoctor());
		return new DoctorProfileView(profile.getId(), author, profile.getProfessionalTitle(), profile.getSpecialty(),
				profile.getWorkplace(), profile.getPracticeStartYear(), years,
				VerificationServiceImpl.mask(profile.getLicenseNumber()), user.bio(),
				(int) Math.min(Integer.MAX_VALUE, articleCounts.countActiveArticles(userId)), basis.getStatus().name(),
				profile.isHidden(), revoked ? REVOKED_LABEL : null, pendingUpdate);
	}

	@Override
	@Transactional(readOnly = true)
	public void requireViewable(UUID viewerId, Role viewerRole, UUID userId) {
		userProfiles.getPublicProfile(userId);
		visibleProfile(viewerId, viewerRole, userId);
		approvedBasis(userId);
	}

	/** A hidden profile is seen only by its owner and an ADMIN; anyone else, like a missing one, gets 404. */
	private DoctorProfile visibleProfile(UUID viewerId, Role viewerRole, UUID userId) {
		DoctorProfile profile = profiles.findByAccountId(userId).orElseThrow(AppException::notFound);
		if (profile.isHidden() && !viewerId.equals(userId) && viewerRole != Role.ADMIN) {
			throw AppException.notFound();
		}
		return profile;
	}

	private DoctorVerification approvedBasis(UUID userId) {
		return verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(userId, BASIS)
			.orElseThrow(AppException::notFound);
	}

	/**
	 * The newest valid consent of this owner: the snapshot of the request the profile rests on, or a receipt written
	 * by {@link #setHidden}. A receipt counts only when its JSON has the expected shape and it names a verification
	 * request of this same owner; anything else is ignored, never trusted (DV-DEC-01).
	 */
	private Consent consentInForce(UUID accountId, DoctorProfile profile, DoctorVerification basis) {
		Consent best = new Consent(basis.getConsentVersion(), basis.getConsentedAt());
		for (AuditEntry entry : auditLog.findRecent(accountId, RECEIPT_ACTION, RECEIPT_TARGET, profile.getId(),
				RECEIPT_SCAN_LIMIT)) {
			Consent receipt = validReceipt(entry.metadata(), accountId);
			if (receipt != null && receipt.at().isAfter(best.at())) {
				best = receipt;
			}
		}
		return best;
	}

	private Consent validReceipt(Map<String, Object> metadata, UUID ownerId) {
		if (metadata == null || !Boolean.FALSE.equals(metadata.get("hidden"))
				|| !(metadata.get("consentVersion") instanceof String version) || version.isBlank()
				|| version.length() > CONSENT_VERSION_MAX || !(metadata.get("consentedAt") instanceof String at)
				|| !(metadata.get("verificationId") instanceof String verificationId)) {
			return null;
		}
		try {
			// Parse everything first: a malformed receipt costs no database read.
			UUID id = UUID.fromString(verificationId);
			Instant consentedAt = Instant.parse(at);
			boolean theirs = verifications.findById(id).filter(v -> v.getAccountId().equals(ownerId)).isPresent();
			return theirs ? new Consent(version, consentedAt) : null;
		}
		catch (IllegalArgumentException | DateTimeParseException ex) {
			return null;
		}
	}

	private record Consent(String version, Instant at) {
	}

}
