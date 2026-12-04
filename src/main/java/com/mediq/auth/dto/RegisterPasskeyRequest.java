package com.mediq.auth.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request payload for {@code POST /api/v1/auth/passkey/register} (API-AUTH-13, UC-AUTH-008.1). */
public record RegisterPasskeyRequest(
		@NotBlank
		String challenge,

		@NotNull
		@Valid
		AttestationCredentialPayload credential,

		@Size(max = 50)
		String name) {
}
