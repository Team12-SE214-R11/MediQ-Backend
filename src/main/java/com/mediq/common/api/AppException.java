package com.mediq.common.api;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The exception business code throws to produce an API error. {@code GlobalExceptionHandler} turns it into an
 * {@code ErrorResponse} using the status and code of its {@link ErrorCode}.
 *
 * <p>It is unchecked, so a surrounding {@code @Transactional} method rolls back by default. If state must be persisted
 * together with the error (for example a failed-login counter), configure {@code noRollbackFor} or save it in a
 * separate transaction.
 */
public class AppException extends RuntimeException {

	private final transient ErrorCode errorCode;
	private final transient Map<String, Object> details;
	private final transient List<FieldErrorItem> errors;

	public AppException(ErrorCode errorCode) {
		this(errorCode, errorCode.defaultMessage());
	}

	/** Overrides the default message, for cases that need a more specific wording. */
	public AppException(ErrorCode errorCode, String message) {
		this(errorCode, message, null, null);
	}

	protected AppException(ErrorCode errorCode, String message, Map<String, ?> details, List<FieldErrorItem> errors) {
		super(message);
		this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
		// Not Map.copyOf: null values are meaningful, e.g. suspendedUntil = null for an indefinite suspension.
		this.details = details == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(details));
		this.errors = errors == null ? null : List.copyOf(errors);
	}

	/** Error carrying extra machine-readable data in {@code details}. */
	public static AppException withDetails(ErrorCode errorCode, Map<String, ?> details) {
		return new AppException(errorCode, errorCode.defaultMessage(), details, null);
	}

	/** {@code details.reason} of a {@code TOKEN_REVOKED} that is caused by a suspension of the account. */
	public static final String REASON_ACCOUNT_SUSPENDED = "ACCOUNT_SUSPENDED";

	/**
	 * 401 TOKEN_REVOKED for a session that ended because the account is suspended, so that the client can show the
	 * suspension instead of a plain "signed out". {@code suspendedUntil} is null for an indefinite suspension.
	 */
	public static AppException tokenRevokedBySuspension(Instant suspendedUntil) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("reason", REASON_ACCOUNT_SUSPENDED);
		details.put("suspendedUntil", suspendedUntil);
		return withDetails(CommonErrorCode.TOKEN_REVOKED, details);
	}

	/** 422 VALIDATION_FAILED for rules that Bean Validation annotations cannot express. */
	public static AppException validation(List<FieldErrorItem> errors) {
		if (errors == null || errors.isEmpty()) {
			throw new IllegalArgumentException("A validation error needs at least one field error");
		}
		CommonErrorCode code = CommonErrorCode.VALIDATION_FAILED;
		return new AppException(code, code.defaultMessage(), null, errors);
	}

	public static AppException validation(String field, FieldErrorCode code) {
		return validation(List.of(FieldErrorItem.of(field, code)));
	}

	public static AppException validation(String field, FieldErrorCode code, String message) {
		return validation(List.of(new FieldErrorItem(field, code, message)));
	}

	public static AppException notFound() {
		return new AppException(CommonErrorCode.NOT_FOUND);
	}

	public static AppException notOwner() {
		return new AppException(CommonErrorCode.NOT_OWNER);
	}

	public ErrorCode getErrorCode() {
		return errorCode;
	}

	public Map<String, Object> getDetails() {
		return details;
	}

	public List<FieldErrorItem> getErrors() {
		return errors;
	}

}
