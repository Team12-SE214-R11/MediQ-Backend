package com.mediq.common.api;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Turns exceptions raised while Spring MVC handles a request into the shared {@link ErrorResponse}. */
@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	private static final MediaType JSON_UTF8 = new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);

	/** Field name reported when the container rejects an upload before the controller is reached. */
	private static final String UPLOAD_FIELD = "file";

	@ExceptionHandler(AppException.class)
	ResponseEntity<ErrorResponse> handleAppException(AppException exception, HttpServletRequest request) {
		if (exception.getErrorCode().status().is5xxServerError()) {
			log.error("Server error on {} {}", request.getMethod(), request.getRequestURI(), exception);
		}
		return respond(ErrorResponse.of(exception));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ErrorResponse> handleInvalidBody(MethodArgumentNotValidException exception) {
		return validationFailed(ValidationErrorMapper.fromErrors(exception.getBindingResult()));
	}

	@ExceptionHandler(HandlerMethodValidationException.class)
	ResponseEntity<ErrorResponse> handleInvalidParameters(HandlerMethodValidationException exception,
			HttpServletRequest request) {
		if (exception.isForReturnValue()) {
			return internalError(exception, request);
		}
		return validationFailed(
				ValidationErrorMapper.fromParameterResults(exception.getParameterValidationResults()));
	}

	@ExceptionHandler(ConstraintViolationException.class)
	ResponseEntity<ErrorResponse> handleConstraintViolation(ConstraintViolationException exception) {
		return validationFailed(ValidationErrorMapper.fromViolations(exception.getConstraintViolations()));
	}

	/** A path variable or query parameter that cannot be converted, e.g. a malformed UUID. */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
		return validationFailed(exception.getName(), FieldErrorCode.INVALID_FORMAT);
	}

	@ExceptionHandler(MissingServletRequestParameterException.class)
	ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException exception) {
		return validationFailed(exception.getParameterName(), FieldErrorCode.REQUIRED);
	}

	@ExceptionHandler(MissingServletRequestPartException.class)
	ResponseEntity<ErrorResponse> handleMissingPart(MissingServletRequestPartException exception) {
		return validationFailed(exception.getRequestPartName(), FieldErrorCode.REQUIRED);
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<ErrorResponse> handleUploadTooLarge(MaxUploadSizeExceededException exception) {
		return validationFailed(UPLOAD_FIELD, FieldErrorCode.FILE_TOO_LARGE);
	}

	/**
	 * Broken JSON is a structural problem (400); well-formed JSON holding a wrong value for a known field, such as an
	 * unknown enum constant, is a field error (422).
	 */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException exception) {
		if (exception.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
			return validationFailed(fieldPath(mismatch.getPath()), FieldErrorCode.INVALID_FORMAT);
		}
		return respond(ErrorResponse.of(CommonErrorCode.MALFORMED_REQUEST));
	}

	/** An unmapped method on a known path counts as an unknown route: the contract has no 405 code. */
	@ExceptionHandler({ NoResourceFoundException.class, NoHandlerFoundException.class,
			HttpRequestMethodNotSupportedException.class })
	ResponseEntity<ErrorResponse> handleUnknownRoute(Exception exception) {
		return respond(ErrorResponse.of(CommonErrorCode.NOT_FOUND));
	}

	/**
	 * A constraint or trigger that the service did not check first. The exception itself is not logged: the database
	 * message quotes the offending values, which may be personal data such as an email address.
	 */
	@ExceptionHandler(DataIntegrityViolationException.class)
	ResponseEntity<ErrorResponse> handleDataIntegrity(DataIntegrityViolationException exception,
			HttpServletRequest request) {
		log.error("Data integrity violation on {} {} (constraint: {}, SQLState: {})", request.getMethod(),
				request.getRequestURI(), constraintName(exception), sqlState(exception));
		return respond(ErrorResponse.of(CommonErrorCode.INTERNAL_ERROR));
	}

	@ExceptionHandler(AccessDeniedException.class)
	ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException exception) {
		return respond(ErrorResponse.of(CommonErrorCode.ROLE_NOT_ALLOWED));
	}

	@ExceptionHandler(AuthenticationException.class)
	ResponseEntity<ErrorResponse> handleAuthenticationException(AuthenticationException exception) {
		return respond(ErrorResponse.of(CommonErrorCode.UNAUTHENTICATED));
	}

	/**
	 * Fallback. Remaining Spring MVC client errors (unsupported Content-Type, missing header, ...) are reported as 400;
	 * everything else is a 500 whose cause is logged but never returned to the client.
	 */
	@ExceptionHandler(Exception.class)
	ResponseEntity<ErrorResponse> handleUnexpected(Exception exception, HttpServletRequest request) {
		if (exception instanceof org.springframework.web.ErrorResponse springError
				&& springError.getStatusCode().is4xxClientError()) {
			ErrorCode code = springError.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND) ? CommonErrorCode.NOT_FOUND
					: CommonErrorCode.MALFORMED_REQUEST;
			return respond(ErrorResponse.of(code));
		}
		return internalError(exception, request);
	}

	private ResponseEntity<ErrorResponse> internalError(Exception exception, HttpServletRequest request) {
		log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), exception);
		return respond(ErrorResponse.of(CommonErrorCode.INTERNAL_ERROR));
	}

	private static ResponseEntity<ErrorResponse> validationFailed(String field, FieldErrorCode code) {
		return validationFailed(List.of(FieldErrorItem.of(field, code)));
	}

	private static ResponseEntity<ErrorResponse> validationFailed(List<FieldErrorItem> errors) {
		return respond(ErrorResponse.of(CommonErrorCode.VALIDATION_FAILED, errors));
	}

	private static ResponseEntity<ErrorResponse> respond(ErrorResponse body) {
		ResponseEntity.BodyBuilder builder = ResponseEntity.status(body.status()).contentType(JSON_UTF8);
		if (body.status() == HttpStatus.TOO_MANY_REQUESTS.value() && body.details() != null
				&& body.details().get("retryAfterSeconds") instanceof Number retryAfter) {
			builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1L, retryAfter.longValue())));
		}
		return builder.body(body);
	}

	private static String constraintName(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof org.hibernate.exception.ConstraintViolationException violation) {
				return violation.getConstraintName();
			}
		}
		return null;
	}

	private static String sqlState(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sqlException) {
				return sqlException.getSQLState();
			}
		}
		return null;
	}

	private static String fieldPath(List<JacksonException.Reference> references) {
		StringBuilder path = new StringBuilder();
		for (JacksonException.Reference reference : references) {
			if (reference.getPropertyName() == null) {
				path.append('[').append(reference.getIndex()).append(']');
			}
			else {
				if (!path.isEmpty()) {
					path.append('.');
				}
				path.append(reference.getPropertyName());
			}
		}
		return path.toString();
	}

}
