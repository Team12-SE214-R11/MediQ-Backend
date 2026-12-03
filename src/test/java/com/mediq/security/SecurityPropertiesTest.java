package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

class SecurityPropertiesTest {

	private static final String SAMPLE_DEV_SECRET = "local-dev-jwt-secret-change-before-production-0123456789abcdef";

	@Test
	void allowsSampleDevSecretWhenCookieSecureIsFalse() {
		assertThatNoException().isThrownBy(() -> new SecurityProperties(
				new SecurityProperties.Jwt(SAMPLE_DEV_SECRET, Duration.ofMinutes(15), Duration.ofDays(7)),
				new SecurityProperties.Cookie(false), new SecurityProperties.Cors(List.of())));
	}

	@Test
	void rejectsSampleDevSecretWhenCookieSecureIsTrue() {
		assertThatThrownBy(() -> new SecurityProperties(
				new SecurityProperties.Jwt(SAMPLE_DEV_SECRET, Duration.ofMinutes(15), Duration.ofDays(7)),
				new SecurityProperties.Cookie(true), new SecurityProperties.Cors(List.of())))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("MEDIQ_JWT_SECRET");
	}

}
