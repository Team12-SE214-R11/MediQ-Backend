package com.mediq.verification.dto;

import jakarta.validation.constraints.NotBlank;

/** The HTTP mapper trims the decision reason before Bean Validation. */
public record ReviewReason(@NotBlank String reason) {
}
