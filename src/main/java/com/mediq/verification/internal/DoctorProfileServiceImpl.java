package com.mediq.verification.internal;

import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.verification.DoctorProfileRepository;
import com.mediq.verification.DoctorProfileService;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.dto.VisibilityResponse;
import com.mediq.verification.entity.DoctorProfile;
import com.mediq.verification.entity.DoctorVerification;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DoctorProfileServiceImpl implements DoctorProfileService {

	private final DoctorProfileRepository profiles;
	private final DoctorVerificationRepository verifications;
	private final UserAccountService userAccounts;

	public DoctorProfileServiceImpl(DoctorProfileRepository profiles, DoctorVerificationRepository verifications,
			UserAccountService userAccounts) {
		this.profiles = profiles;
		this.verifications = verifications;
		this.userAccounts = userAccounts;
	}

	@Override
	@Transactional
	public VisibilityResponse setHidden(UUID accountId, boolean hidden) {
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
		if (profile.isHidden() != hidden) {
			profile.setHidden(hidden);
			profiles.saveAndFlush(profile);
		}
		DoctorVerification basis = verifications
			.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(accountId,
					EnumSet.of(VerificationStatus.APPROVED, VerificationStatus.REVOKED))
			.orElseThrow(() -> new IllegalStateException("Doctor profile of " + accountId + " has no approved request"));
		return new VisibilityResponse(profile.isHidden(), basis.getConsentVersion(), basis.getConsentedAt());
	}

}
