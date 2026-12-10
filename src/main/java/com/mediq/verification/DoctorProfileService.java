package com.mediq.verification;

import java.util.UUID;

import com.mediq.verification.dto.VisibilityResponse;

/** The doctor's own control over the public Doctor Profile (FR-11, BR-32). */
public interface DoctorProfileService {

	/**
	 * Shows or hides the caller's Doctor Profile. Setting the value it already has succeeds and changes nothing.
	 *
	 * @throws com.mediq.common.api.AppException 403 {@code ROLE_NOT_ALLOWED} when the stored role is no longer
	 *         VERIFIED_DOCTOR or the account is not ACTIVE; 404 {@code NOT_FOUND} when there is no profile yet
	 */
	VisibilityResponse setHidden(UUID accountId, boolean hidden);

}
