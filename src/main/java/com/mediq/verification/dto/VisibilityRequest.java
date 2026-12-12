package com.mediq.verification.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code PUT /doctors/me/visibility}: {@code hidden = true} takes the profile off public pages (BR-32).
 * {@code consentAccepted} is the re-consent flag: showing the profile again after the consent version changed needs
 * it to be true (DV-DEC-01); {@code hidden = true} never does.
 */
public record VisibilityRequest(@NotNull Boolean hidden, Boolean consentAccepted) {
}
