package com.mediq.security;

import java.io.IOException;
import java.util.Locale;

import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.ErrorResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * Translates Spring Security 401 failures from the filter chain into the shared {@code ErrorResponse} envelope.
 */
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

	private final ErrorResponseWriter errorResponseWriter;

	public RestAuthenticationEntryPoint(ErrorResponseWriter errorResponseWriter) {
		this.errorResponseWriter = errorResponseWriter;
	}

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response,
			AuthenticationException authException) throws IOException {
		errorResponseWriter.write(response, resolveCode(authException));
	}

	private static CommonErrorCode resolveCode(AuthenticationException exception) {
		if (exception instanceof InvalidBearerTokenException) {
			String message = exception.getMessage() == null ? "" : exception.getMessage().toLowerCase(Locale.ROOT);
			if (message.contains("expired")) {
				return CommonErrorCode.TOKEN_EXPIRED;
			}
			return CommonErrorCode.TOKEN_INVALID;
		}
		if (exception instanceof OAuth2AuthenticationException) {
			return CommonErrorCode.TOKEN_INVALID;
		}
		return CommonErrorCode.UNAUTHENTICATED;
	}

}
