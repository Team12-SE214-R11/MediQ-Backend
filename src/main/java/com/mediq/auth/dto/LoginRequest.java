package com.mediq.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request payload for {@code POST /api/v1/auth/login} (API-AUTH-04, UC-AUTH-003). */
public record LoginRequest(
		@NotBlank
		@Size(max = 254)
		@Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "INVALID_FORMAT")
		String email,

		@NotBlank
		String password) {
}
