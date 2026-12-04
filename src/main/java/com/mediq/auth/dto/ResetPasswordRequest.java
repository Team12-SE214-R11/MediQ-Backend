package com.mediq.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Request payload for {@code POST /api/v1/auth/reset-password} (API-AUTH-08, UC-AUTH-006). */
public record ResetPasswordRequest(
		@NotBlank
		String token,

		@NotBlank
		@ValidNewPassword
		String newPassword) {
}
