package com.mediq.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request payload for {@code POST /api/v1/auth/forgot-password} (API-AUTH-07, UC-AUTH-006). */
public record ForgotPasswordRequest(
		@NotBlank
		@Size(max = 254)
		@Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "INVALID_FORMAT")
		String email) {
}
