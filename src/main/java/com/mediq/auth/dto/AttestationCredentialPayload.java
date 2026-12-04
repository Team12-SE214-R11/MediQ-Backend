package com.mediq.auth.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** W3C WebAuthn attestation payload from {@code navigator.credentials.create()} (API-AUTH-13). */
public record AttestationCredentialPayload(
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
		AttestationResponsePayload response,

		Map<String, Object> clientExtensionResults) {

	public record AttestationResponsePayload(
			@NotBlank
			@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
			String clientDataJSON,

			@NotBlank
			@Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "INVALID_FORMAT")
			String attestationObject,

			List<String> transports) {
	}

}
