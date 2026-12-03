package com.mediq.security;

import java.time.Duration;

import com.mediq.common.api.ApiWebConfig;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Builds and clears the {@code refreshToken} HttpOnly cookie according to NFR-04.5 and OpenAPI {@code auth.yaml}.
 */
@Component
public class RefreshCookieFactory {

	public static final String COOKIE_NAME = "refreshToken";

	public static final String COOKIE_PATH = ApiWebConfig.API_PREFIX + "/auth";

	private final SecurityProperties properties;

	public RefreshCookieFactory(SecurityProperties properties) {
		this.properties = properties;
	}

	public ResponseCookie create(String refreshToken) {
		return baseBuilder(refreshToken, properties.jwt().refreshTtl()).build();
	}

	public ResponseCookie clear() {
		return baseBuilder("", Duration.ZERO).build();
	}

	private ResponseCookie.ResponseCookieBuilder baseBuilder(String value, Duration maxAge) {
		return ResponseCookie.from(COOKIE_NAME, value)
			.httpOnly(true)
			.secure(properties.cookie().secure())
			.sameSite("Strict")
			.path(COOKIE_PATH)
			.maxAge(maxAge);
	}

}
