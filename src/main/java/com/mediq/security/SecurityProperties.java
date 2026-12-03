package com.mediq.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Security configuration properties bound from {@code mediq.security.*}.
 */
@ConfigurationProperties(prefix = "mediq.security")
public record SecurityProperties(Jwt jwt, Cookie cookie, Cors cors) {

	private static final int MIN_HS256_SECRET_BYTES = 32;
	private static final Set<String> SAMPLE_SECRETS = Set.of(
			"local-dev-jwt-secret-change-before-production-0123456789abcdef",
			"change-me");

	public SecurityProperties {
		if (jwt == null) {
			throw new IllegalArgumentException("mediq.security.jwt must be configured");
		}
		if (cookie == null) {
			cookie = new Cookie(false);
		}
		if (cookie.secure() && SAMPLE_SECRETS.contains(jwt.secret())) {
			throw new IllegalArgumentException(
					"MEDIQ_JWT_SECRET must not use the sample development secret when mediq.security.cookie.secure=true");
		}
		if (cors == null) {
			cors = new Cors(List.of());
		}
	}

	public record Jwt(String secret, Duration accessTtl, Duration refreshTtl) {

		public Jwt {
			if (secret == null || secret.isBlank()) {
				throw new IllegalArgumentException("MEDIQ_JWT_SECRET must be set and non-blank");
			}
			if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_HS256_SECRET_BYTES) {
				throw new IllegalArgumentException(
						"MEDIQ_JWT_SECRET must be at least " + MIN_HS256_SECRET_BYTES + " bytes for HS256");
			}
			accessTtl = accessTtl != null ? accessTtl : Duration.ofMinutes(15);
			refreshTtl = refreshTtl != null ? refreshTtl : Duration.ofDays(7);
			if (accessTtl.isZero() || accessTtl.isNegative()) {
				throw new IllegalArgumentException("mediq.security.jwt.access-ttl must be positive");
			}
			if (refreshTtl.isZero() || refreshTtl.isNegative()) {
				throw new IllegalArgumentException("mediq.security.jwt.refresh-ttl must be positive");
			}
		}

	}

	public record Cookie(boolean secure) {
	}

	public record Cors(List<String> allowedOrigins) {

		public Cors {
			allowedOrigins = allowedOrigins == null ? List.of()
					: allowedOrigins.stream()
						.map(String::strip)
						.filter(origin -> !origin.isEmpty())
						.distinct()
						.toList();
		}

	}

}
