package com.mediq.verification.internal;

import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.user.DoctorBadgeLookup;
import com.mediq.verification.DoctorProfileRepository;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.VerificationStatus;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Real badge of an account (BR-05, BR-32), replacing the role-based fallback in {@code UserModuleConfig}.
 * {@code verifiedDoctor} needs the role and an APPROVED verification; the link depends only on the profile, so a
 * hidden profile keeps the badge without a link, and a public REVOKED profile keeps the link without the badge.
 */
@Component
class DoctorBadgeLookupImpl implements DoctorBadgeLookup {

	private final DoctorProfileRepository profiles;

	private final DoctorVerificationRepository verifications;

	DoctorBadgeLookupImpl(DoctorProfileRepository profiles, DoctorVerificationRepository verifications) {
		this.profiles = profiles;
		this.verifications = verifications;
	}

	@Override
	@Transactional(readOnly = true)
	public DoctorBadge badgeOf(UUID accountId, Role role) {
		boolean verified = role == Role.VERIFIED_DOCTOR
				&& verifications.existsByAccountIdAndStatus(accountId, VerificationStatus.APPROVED);
		String url = profiles.findByAccountId(accountId)
			.filter(p -> !p.isHidden())
			.map(p -> "/doctors/" + accountId)
			.orElse(null);
		return new DoctorBadge(verified, url);
	}

}
