package com.mediq.auth.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Request payload for {@code POST /api/v1/auth/passkey/login} (API-AUTH-11, UC-AUTH-008.2). */
public record PasskeyLoginRequest(
		@NotBlank
		String challenge,

		@NotNull
		@Valid
		AssertionCredentialPayload credential) {
}
