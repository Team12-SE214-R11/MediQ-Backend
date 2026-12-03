package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.springframework.http.ResponseCookie;

class RefreshCookieFactoryTest {

	private static RefreshCookieFactory factory(boolean secure) {
		SecurityProperties props = new SecurityProperties(
				new SecurityProperties.Jwt("0123456789abcdef0123456789abcdef", Duration.ofMinutes(15),
						Duration.ofDays(7)),
				new SecurityProperties.Cookie(secure), new SecurityProperties.Cors(List.of()));
		return new RefreshCookieFactory(props);
	}

	@Test
	void createsHttpOnlyStrictCookieScopedToAuthPath() {
		ResponseCookie cookie = factory(true).create("rt.jwt.value");

		assertThat(cookie.getName()).isEqualTo("refreshToken");
		assertThat(cookie.getValue()).isEqualTo("rt.jwt.value");
		assertThat(cookie.isHttpOnly()).isTrue();
		assertThat(cookie.isSecure()).isTrue();
		assertThat(cookie.getSameSite()).isEqualTo("Strict");
		assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
		assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7));
	}

	@Test
	void clearsCookieWithZeroMaxAgeAndSameSecurityAttributes() {
		ResponseCookie cleared = factory(false).clear();

		assertThat(cleared.getName()).isEqualTo("refreshToken");
		assertThat(cleared.getValue()).isEmpty();
		assertThat(cleared.isHttpOnly()).isTrue();
		assertThat(cleared.isSecure()).isFalse();
		assertThat(cleared.getSameSite()).isEqualTo("Strict");
		assertThat(cleared.getPath()).isEqualTo("/api/v1/auth");
		assertThat(cleared.getMaxAge()).isEqualTo(Duration.ZERO);
	}

}
