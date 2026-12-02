package com.mediq.common.api;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;

import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.validation.Errors;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;

/** Translates Spring and Bean Validation failures into {@code errors[]} entries. */
final class ValidationErrorMapper {

	private ValidationErrorMapper() {
	}

	static List<FieldErrorItem> fromErrors(Errors errors) {
		List<FieldErrorItem> items = new ArrayList<>();
		for (ObjectError error : errors.getAllErrors()) {
			String field = error instanceof FieldError fieldError ? fieldError.getField() : error.getObjectName();
			if (error.contains(ConstraintViolation.class)) {
				items.add(fromViolation(field, error.unwrap(ConstraintViolation.class)));
			}
			else {
				// Binding failure, e.g. a text value for a numeric property.
				items.add(FieldErrorItem.of(field, FieldErrorCode.INVALID_FORMAT));
			}
		}
		return onePerField(items);
	}

	static List<FieldErrorItem> fromParameterResults(List<ParameterValidationResult> results) {
		List<FieldErrorItem> items = new ArrayList<>();
		for (ParameterValidationResult result : results) {
			if (result instanceof ParameterErrors parameterErrors) {
				items.addAll(fromErrors(parameterErrors));
				continue;
			}
			String field = parameterName(result.getMethodParameter());
			if (result.getContainerIndex() != null) {
				field += "[" + result.getContainerIndex() + "]";
			}
			for (MessageSourceResolvable error : result.getResolvableErrors()) {
				items.add(fromViolation(field, result.unwrap(error, ConstraintViolation.class)));
			}
		}
		return onePerField(items);
	}

	static List<FieldErrorItem> fromViolations(Collection<ConstraintViolation<?>> violations) {
		return onePerField(violations.stream()
			.map(violation -> fromViolation(fieldPath(violation.getPropertyPath()), violation))
			.toList());
	}

	/** Bean Validation does not order violations, so keep one deterministic entry per field. */
	private static List<FieldErrorItem> onePerField(List<FieldErrorItem> items) {
		Map<String, FieldErrorItem> byField = new LinkedHashMap<>();
		for (FieldErrorItem item : items) {
			byField.merge(item.field(), item,
					(first, second) -> second.code().compareTo(first.code()) < 0 ? second : first);
		}
		return List.copyOf(byField.values());
	}

	private static FieldErrorItem fromViolation(String field, ConstraintViolation<?> violation) {
		FieldErrorCode code = codeOf(violation);
		String template = violation.getMessageTemplate();
		// "{...}" is a built-in bundle key; a template naming a FieldErrorCode selects that code. Anything else is a
		// message the DTO author wrote for the user.
		boolean customMessage = !template.startsWith("{") && !template.equals(code.name());
		return new FieldErrorItem(field, code, customMessage ? violation.getMessage() : defaultMessage(code, violation));
	}

	private static FieldErrorCode codeOf(ConstraintViolation<?> violation) {
		for (FieldErrorCode code : FieldErrorCode.values()) {
			if (code.name().equals(violation.getMessageTemplate())) {
				return code;
			}
		}
		Object value = violation.getInvalidValue();
		String annotation = violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName();
		return switch (annotation) {
			case "NotNull" -> FieldErrorCode.REQUIRED;
			case "NotBlank", "NotEmpty" ->
				value == null || isContainer(value) ? FieldErrorCode.REQUIRED : FieldErrorCode.BLANK;
			case "Size", "Length" -> sizeCode(value, intAttribute(violation, "max"));
			case "Min", "Max", "DecimalMin", "DecimalMax", "Range", "Positive", "PositiveOrZero", "Negative",
					"NegativeOrZero", "Past", "PastOrPresent", "Future", "FutureOrPresent" ->
				FieldErrorCode.OUT_OF_RANGE;
			default -> FieldErrorCode.INVALID_FORMAT;
		};
	}

	private static FieldErrorCode sizeCode(Object value, int max) {
		boolean container = isContainer(value);
		if (sizeOf(value) > max) {
			return container ? FieldErrorCode.TOO_MANY_ITEMS : FieldErrorCode.MAX_LENGTH_EXCEEDED;
		}
		if (!container) {
			return FieldErrorCode.MIN_LENGTH_NOT_REACHED;
		}
		return sizeOf(value) == 0 ? FieldErrorCode.REQUIRED : FieldErrorCode.OUT_OF_RANGE;
	}

	private static String defaultMessage(FieldErrorCode code, ConstraintViolation<?> violation) {
		return switch (code) {
			case MAX_LENGTH_EXCEEDED -> limitMessage("Tối đa %d ký tự.", violation, "max", code);
			case MIN_LENGTH_NOT_REACHED -> limitMessage("Tối thiểu %d ký tự.", violation, "min", code);
			case TOO_MANY_ITEMS -> limitMessage("Tối đa %d mục.", violation, "max", code);
			default -> code.defaultMessage();
		};
	}

	/** Falls back to the generic message when a custom constraint selected the code without declaring a limit. */
	private static String limitMessage(String pattern, ConstraintViolation<?> violation, String attribute,
			FieldErrorCode code) {
		Object limit = violation.getConstraintDescriptor().getAttributes().get(attribute);
		return limit instanceof Number ? pattern.formatted(limit) : code.defaultMessage();
	}

	private static int intAttribute(ConstraintViolation<?> violation, String name) {
		return ((Number) violation.getConstraintDescriptor().getAttributes().get(name)).intValue();
	}

	private static boolean isContainer(Object value) {
		return value instanceof Collection<?> || value instanceof Map<?, ?>
				|| (value != null && value.getClass().isArray());
	}

	private static int sizeOf(Object value) {
		return switch (value) {
			case CharSequence text -> text.length();
			case Collection<?> collection -> collection.size();
			case Map<?, ?> map -> map.size();
			default -> Array.getLength(value);
		};
	}

	/** The name the client used: the annotation's explicit name if any, otherwise the Java parameter name. */
	private static String parameterName(MethodParameter parameter) {
		String name = null;
		RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
		RequestHeader requestHeader = parameter.getParameterAnnotation(RequestHeader.class);
		RequestPart requestPart = parameter.getParameterAnnotation(RequestPart.class);
		if (requestParam != null) {
			name = requestParam.name().isEmpty() ? requestParam.value() : requestParam.name();
		}
		else if (requestHeader != null) {
			name = requestHeader.name().isEmpty() ? requestHeader.value() : requestHeader.name();
		}
		else if (requestPart != null) {
			name = requestPart.name().isEmpty() ? requestPart.value() : requestPart.name();
		}
		return name == null || name.isEmpty() ? parameter.getParameterName() : name;
	}

	/**
	 * The field as the client sent it: the property chain of the validated object, with an index for each collection
	 * element ({@code profile.email}, {@code contacts[1].email}, {@code tags[1]}). Method and parameter names are
	 * internal and dropped, unless the parameter itself failed ({@code size}).
	 */
	static String fieldPath(Path path) {
		List<Path.Node> nodes = new ArrayList<>();
		for (Path.Node node : path) {
			switch (node.getKind()) {
				case METHOD, CONSTRUCTOR, CROSS_PARAMETER, RETURN_VALUE -> {
				}
				default -> nodes.add(node);
			}
		}
		if (nodes.size() > 1 && nodes.get(0).getKind() == ElementKind.PARAMETER) {
			nodes.remove(0);
		}

		StringBuilder field = new StringBuilder();
		for (Path.Node node : nodes) {
			if (node.isInIterable()) {
				field.append('[').append(node.getIndex() != null ? node.getIndex() : node.getKey()).append(']');
			}
			boolean named = node.getKind() == ElementKind.PROPERTY || node.getKind() == ElementKind.PARAMETER;
			if (named && node.getName() != null) {
				if (!field.isEmpty()) {
					field.append('.');
				}
				field.append(node.getName());
			}
		}
		return field.toString();
	}

}
