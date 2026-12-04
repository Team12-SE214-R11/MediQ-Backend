package com.mediq.auth.dto;

import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** W3C WebAuthn assertion payload from {@code navigator.credentials.get()} (API-AUTH-11). */
public record AssertionCredentialPayload(
		@NotBlank
		@Size(max = 255)
		@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
		String id,

		@NotBlank
		@Size(max = 255)
		@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
		String rawId,

		@NotBlank
		@Pattern(regexp = "^public-key$", message = "INVALID_FORMAT")
		String type,

		@NotNull
		@Valid
		AssertionResponsePayload response,

		Map<String, Object> clientExtensionResults) {

	public record AssertionResponsePayload(
			@NotBlank
			@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
			String clientDataJSON,

			@NotBlank
			@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
			String authenticatorData,

			@NotBlank
			@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
			String signature,

			@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
			String userHandle) {
	}

}
