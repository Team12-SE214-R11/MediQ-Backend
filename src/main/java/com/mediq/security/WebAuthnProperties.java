package com.mediq.security;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * WebAuthn Relying Party settings bound from {@code mediq.security.webauthn.*}.
 */
@ConfigurationProperties(prefix = "mediq.security.webauthn")
public record WebAuthnProperties(String rpId, String rpName, List<String> allowedOrigins) {

	public WebAuthnProperties {
		if (rpId == null || rpId.isBlank()) {
			throw new IllegalArgumentException("mediq.security.webauthn.rp-id must be configured");
		}
		if (rpName == null || rpName.isBlank()) {
			throw new IllegalArgumentException("mediq.security.webauthn.rp-name must be configured");
		}
		rpId = rpId.strip();
		rpName = rpName.strip();
		allowedOrigins = allowedOrigins == null ? List.of()
				: allowedOrigins.stream()
					.map(String::strip)
					.filter(origin -> !origin.isEmpty())
					.distinct()
					.toList();
		if (allowedOrigins.isEmpty()) {
			throw new IllegalArgumentException("mediq.security.webauthn.allowed-origins must not be empty");
		}
	}

}
