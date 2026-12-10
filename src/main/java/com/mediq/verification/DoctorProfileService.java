package com.mediq.verification;

import java.util.UUID;

import com.mediq.verification.dto.VisibilityResponse;

/** The owner's control over the public Doctor Profile (FR-11, BR-32). */
public interface DoctorProfileService {

	/**
	 * Shows or hides the caller's Doctor Profile. Setting the value it already has succeeds and changes nothing. The
	 * owner is a VERIFIED_DOCTOR, or a NORMAL_USER whose approval was revoked and who still has the profile
	 * (BR-32 keeps it).
	 *
	 * <p>Not done yet (DV-DEC-01, waiting for the review of Khoa and Đạt): showing the profile again after the
	 * consent version changed ({@code 409 CONSENT_REQUIRED}, and the re-consent receipt in the audit log). The
	 * consent in the response is the snapshot of the verification request the profile was built from.
	 *
	 * @throws com.mediq.common.api.AppException 403 {@code ROLE_NOT_ALLOWED} when the account is not ACTIVE, is an
	 *         ADMIN, or is a NORMAL_USER without a profile; 404 {@code NOT_FOUND} when a VERIFIED_DOCTOR has no
	 *         profile yet
	 */
	VisibilityResponse setHidden(UUID accountId, boolean hidden);

}
