package com.mediq.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request payload for {@code POST /api/v1/auth/resend-verification} (API-AUTH-03, UC-AUTH-002.2). */
public record ResendVerificationRequest(
		@NotBlank
		@Size(max = 254)
		@Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "INVALID_FORMAT")
		String email) {
}
