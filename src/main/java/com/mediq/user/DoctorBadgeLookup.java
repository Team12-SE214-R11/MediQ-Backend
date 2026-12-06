package com.mediq.user;

import java.util.UUID;

import com.mediq.security.Role;

/**
 * Badge data owned by the {@code verification} module (BR-05, BR-32). {@code user} sits below {@code verification} in
 * the dependency order, so it defines this interface and {@code verification} implements it. Until that module exists,
 * {@code UserModuleConfig} supplies a role-based fallback.
 */
public interface DoctorBadgeLookup {

	/** Derives the badge of one account at read time; nothing is stored. */
	DoctorBadge badgeOf(UUID accountId, Role role);

	/**
	 * @param verifiedDoctor true while the account holds an effective APPROVED verification
	 * @param doctorProfileUrl link to the public Doctor Profile, or null when there is none or it is hidden
	 */
	record DoctorBadge(boolean verifiedDoctor, String doctorProfileUrl) {
	}

}
