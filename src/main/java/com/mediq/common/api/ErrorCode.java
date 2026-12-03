package com.mediq.common.api;

import org.springframework.http.HttpStatus;

/**
 * Stable business error code returned in {@code ErrorResponse.code} (SRS 3.1.4.4).
 *
 * <p>Each module implements this interface with its own enum. The enum constant name is the wire code, so renaming a
 * constant is a breaking API change.
 */
public interface ErrorCode {

	/** Provided by {@link Enum#name()}. */
	String name();

	HttpStatus status();

	/** User-facing Vietnamese message: states the cause and how to fix it (NFR-08.2). */
	String defaultMessage();

	default String code() {
		return name();
	}

}
