package com.mediq.verification.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of reject and revoke (API-DV-09, API-DV-10). Trimmed before validation. */
public record ReviewReasonRequest(@NotBlank @Size(max = 1000) String reason) {
}
