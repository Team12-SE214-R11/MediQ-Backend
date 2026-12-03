package com.mediq.common.api;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Error body shared by every endpoint (SRS 3.1.4.4). All six fields are always present; {@code errors} and
 * {@code details} are {@code null} when not applicable.
 */
@JsonInclude(value = JsonInclude.Include.ALWAYS, content = JsonInclude.Include.ALWAYS)
public record ErrorResponse(int status, String code, String message, List<FieldErrorItem> errors,
		Map<String, Object> details, Instant timestamp) {

	public static ErrorResponse of(ErrorCode errorCode) {
		return of(errorCode, errorCode.defaultMessage(), null, null);
	}

	public static ErrorResponse of(ErrorCode errorCode, List<FieldErrorItem> errors) {
		return of(errorCode, errorCode.defaultMessage(), errors, null);
	}

	public static ErrorResponse of(AppException exception) {
		return of(exception.getErrorCode(), exception.getMessage(), exception.getErrors(), exception.getDetails());
	}

	private static ErrorResponse of(ErrorCode errorCode, String message, List<FieldErrorItem> errors,
			Map<String, Object> details) {
		return new ErrorResponse(errorCode.status().value(), errorCode.code(), message, errors, details,
				Instant.now().truncatedTo(ChronoUnit.SECONDS));
	}

}
