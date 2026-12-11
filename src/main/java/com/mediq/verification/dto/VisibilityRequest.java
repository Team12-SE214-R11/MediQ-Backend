package com.mediq.verification.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code PUT /doctors/me/visibility}: {@code hidden = true} takes the profile off public pages (BR-32).
 * {@code consentAccepted} is the optional re-consent flag of the contract; it is accepted but not acted on yet (see
 * {@code DoctorProfileService}).
 */
public record VisibilityRequest(@NotNull Boolean hidden, Boolean consentAccepted) {
}
