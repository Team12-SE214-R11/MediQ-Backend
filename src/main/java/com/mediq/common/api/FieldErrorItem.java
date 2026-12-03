package com.mediq.common.api;

/**
 * One entry of {@code errors[]} in a 422 response.
 *
 * @param field JSON field or parameter name, e.g. {@code title}, {@code certificateFiles[0]},
 * {@code credential.response.signature}
 */
public record FieldErrorItem(String field, FieldErrorCode code, String message) {

	public static FieldErrorItem of(String field, FieldErrorCode code) {
		return new FieldErrorItem(field, code, code.defaultMessage());
	}

}
