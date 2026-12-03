package com.mediq.auth.dto;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * Checks NFR-04.2 / OpenAPI {@code NewPassword}: 8-64 characters containing at least one ASCII lowercase letter,
 * ASCII uppercase letter, ASCII digit, and one special character from {@code !@#$%^&*,./<>?-_=+~}.
 */
public class NewPasswordValidator implements ConstraintValidator<ValidNewPassword, String> {

	private static final int MIN_LENGTH = 8;
	private static final int MAX_LENGTH = 64;
	private static final String SPECIAL_CHARS = "!@#$%^&*,./<>?-_=+~";

	@Override
	public boolean isValid(String value, ConstraintValidatorContext context) {
		if (value == null || value.isEmpty()) {
			return true;
		}
		int length = value.length();
		if (length < MIN_LENGTH || length > MAX_LENGTH) {
			return false;
		}
		boolean hasLower = false;
		boolean hasUpper = false;
		boolean hasDigit = false;
		boolean hasSpecial = false;
		for (int i = 0; i < length; i++) {
			char ch = value.charAt(i);
			if (ch >= 'a' && ch <= 'z') {
				hasLower = true;
			}
			else if (ch >= 'A' && ch <= 'Z') {
				hasUpper = true;
			}
			else if (ch >= '0' && ch <= '9') {
				hasDigit = true;
			}
			else if (SPECIAL_CHARS.indexOf(ch) >= 0) {
				hasSpecial = true;
			}
		}
		return hasLower && hasUpper && hasDigit && hasSpecial;
	}

}
