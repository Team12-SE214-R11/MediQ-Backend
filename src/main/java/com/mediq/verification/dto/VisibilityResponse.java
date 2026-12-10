package com.mediq.verification.dto;

import java.time.Instant;

/**
 * Visibility of the caller's Doctor Profile after the change (API-DV-13), with the consent that the profile rests on:
 * the snapshot of the approved verification request it was built from.
 */
public record VisibilityResponse(boolean hidden, String consentVersion, Instant consentedAt) {
}
