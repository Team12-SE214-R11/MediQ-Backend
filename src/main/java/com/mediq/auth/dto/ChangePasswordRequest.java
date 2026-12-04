package com.mediq.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Request payload for {@code PUT /api/v1/auth/password} (API-AUTH-17, UC-AUTH-012). */
public record ChangePasswordRequest(
		@NotBlank
		String currentPassword,

		@NotBlank
		@ValidNewPassword
		String newPassword) {
}
