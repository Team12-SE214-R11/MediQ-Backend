package com.mediq.security;

import java.io.IOException;

import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.ErrorResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Translates Spring Security 403 failures from the filter chain into the shared {@code ROLE_NOT_ALLOWED} response.
 */
public class RestAccessDeniedHandler implements AccessDeniedHandler {

	private final ErrorResponseWriter errorResponseWriter;

	public RestAccessDeniedHandler(ErrorResponseWriter errorResponseWriter) {
		this.errorResponseWriter = errorResponseWriter;
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
			AccessDeniedException accessDeniedException) throws IOException {
		errorResponseWriter.write(response, CommonErrorCode.ROLE_NOT_ALLOWED);
	}

}
