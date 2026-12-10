package com.mediq.verification.internal;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.verification.DoctorProfileRepository;
import com.mediq.verification.DoctorProfileService;
import com.mediq.verification.dto.VisibilityResponse;
import com.mediq.verification.entity.DoctorProfile;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DoctorProfileServiceImpl implements DoctorProfileService {

	private final DoctorProfileRepository profiles;
	private final UserAccountService userAccounts;

	public DoctorProfileServiceImpl(DoctorProfileRepository profiles, UserAccountService userAccounts) {
		this.profiles = profiles;
		this.userAccounts = userAccounts;
	}

	@Override
	@Transactional
	public VisibilityResponse setHidden(UUID accountId, boolean hidden) {
		// The role comes from the account row, not the token: a revoked doctor may still hold a valid token.
		boolean allowed = userAccounts.findActiveOrSuspendedById(accountId)
			.filter(account -> account.status() == AccountStatus.ACTIVE && account.role() == Role.VERIFIED_DOCTOR)
			.isPresent();
		if (!allowed) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
		DoctorProfile profile = profiles.lockByAccountId(accountId).orElseThrow(AppException::notFound);
		if (profile.isHidden() != hidden) {
			profile.setHidden(hidden);
			// Flush so the updated_at trigger has run and the response carries the new stamp.
			profiles.saveAndFlush(profile);
		}
		return new VisibilityResponse(profile.isHidden(), profile.getUpdatedAt());
	}

}
