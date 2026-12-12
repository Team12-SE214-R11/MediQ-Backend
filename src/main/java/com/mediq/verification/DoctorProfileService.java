package com.mediq.verification;

import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.verification.dto.DoctorProfileView;
import com.mediq.verification.dto.VisibilityResponse;

/** The public Doctor Profile and the owner's control over it (FR-11, BR-32). */
public interface DoctorProfileService {

	/**
	 * Shows or hides the caller's Doctor Profile. Setting the value it already has succeeds and changes nothing. The
	 * owner is a VERIFIED_DOCTOR, or a NORMAL_USER whose approval was revoked and who still has the profile
	 * (BR-32 keeps it).
	 *
	 * <p>Showing it again needs fresh consent when the consent in force is not the current version (DV-DEC-01): the
	 * caller must send {@code consentAccepted = true}, and the server then stores an immutable receipt in the audit
	 * log in the same transaction. The consent in force is the newest valid one of the approved request's snapshot and
	 * the receipts of this owner.
	 *
	 * @param consentAccepted the re-consent flag of the request; may be null
	 * @throws com.mediq.common.api.AppException 403 {@code ROLE_NOT_ALLOWED} when the account is not ACTIVE, is an
	 *         ADMIN, is a NORMAL_USER without a profile, or owns a profile that has no approved or revoked request
	 *         (a broken invariant, logged); 404 {@code NOT_FOUND} when a VERIFIED_DOCTOR has no profile yet; 409
	 *         {@code CONSENT_REQUIRED} with {@code details.consentVersion} when the profile is shown again without
	 *         the needed consent, leaving it hidden
	 */
	VisibilityResponse setHidden(UUID accountId, boolean hidden, Boolean consentAccepted);

	/**
	 * The public profile of one doctor (API-DV-11).
	 *
	 * @param viewerId the signed-in account
	 * @param viewerRole its role; an ADMIN may read a hidden profile, like the owner
	 * @throws com.mediq.common.api.AppException 404 {@code NOT_FOUND} when the account is missing, deleted or an
	 *         ADMIN, was never approved, or is hidden from this viewer
	 */
	DoctorProfileView getProfile(UUID viewerId, Role viewerRole, UUID userId);

	/**
	 * The same visibility rule as {@link #getProfile}, without building the view (for the doctor's article list).
	 *
	 * @throws com.mediq.common.api.AppException 404 {@code NOT_FOUND} under the same conditions as {@link #getProfile}
	 */
	void requireViewable(UUID viewerId, Role viewerRole, UUID userId);

}
