package com.mediq.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request payload for {@code PATCH /api/v1/auth/passkeys/{id}} (API-AUTH-15, UC-AUTH-011.2). */
public record RenamePasskeyRequest(
		@NotBlank
		@Size(max = 50)
		String name) {
}
