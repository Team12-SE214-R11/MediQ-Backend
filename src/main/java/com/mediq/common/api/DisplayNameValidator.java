package com.mediq.common.api;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** Allows Unicode letters, ASCII digits 0-9, spaces, {@code _}, {@code -}, and {@code .}. */
public class DisplayNameValidator implements ConstraintValidator<ValidDisplayName, String> {

	@Override
	public boolean isValid(String value, ConstraintValidatorContext context) {
		if (value == null || value.isEmpty()) {
			return true;
		}
		return value.codePoints().allMatch(DisplayNameValidator::isAllowedCodePoint);
	}

	private static boolean isAllowedCodePoint(int cp) {
		return Character.isLetter(cp) || (cp >= '0' && cp <= '9') || cp == ' ' || cp == '_' || cp == '-' || cp == '.';
	}

}
