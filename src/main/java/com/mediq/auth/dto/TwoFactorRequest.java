package com.mediq.auth.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Request payload for {@code PUT /api/v1/auth/2fa} (API-AUTH-09, UC-AUTH-007.1). Conditional validation for
 * {@code ENABLE}/{@code DISABLE} runs in the service layer.
 */
public record TwoFactorRequest(
		@NotNull
		TwoFactorAction action,

		String currentPassword,

		String totpCode) {
}
