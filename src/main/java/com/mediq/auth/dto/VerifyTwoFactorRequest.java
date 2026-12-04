package com.mediq.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Request payload for {@code POST /api/v1/auth/2fa/verify} (API-AUTH-10, UC-AUTH-007.2). */
public record VerifyTwoFactorRequest(
		@NotBlank
		String challengeToken,

		@NotBlank
		@Pattern(regexp = "^[0-9]{6}$", message = "INVALID_FORMAT")
		String totpCode) {
}
