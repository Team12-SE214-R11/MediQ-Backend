package com.mediq.common.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/**
 * Writes an {@link ErrorResponse} straight to the servlet response. For code that runs outside Spring MVC, such as
 * servlet filters, an {@code AuthenticationEntryPoint} or an {@code AccessDeniedHandler}, where
 * {@link GlobalExceptionHandler} is not invoked.
 */
@Component
public class ErrorResponseWriter {

	private final JsonMapper jsonMapper;

	public ErrorResponseWriter(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	public void write(HttpServletResponse response, ErrorCode errorCode) throws IOException {
		write(response, ErrorResponse.of(errorCode));
	}

	public void write(HttpServletResponse response, AppException exception) throws IOException {
		write(response, ErrorResponse.of(exception));
	}

	private void write(HttpServletResponse response, ErrorResponse body) throws IOException {
		response.setStatus(body.status());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		response.getOutputStream().write(jsonMapper.writeValueAsBytes(body));
	}

}
