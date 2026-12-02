package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;

import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

class ValidationErrorMapperTest {

	private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

	private static final Profile VALID = new Profile("user@example.test");

	record Profile(@Email String email) {
	}

	record Signup(@Valid Profile profile, @Valid List<Profile> contacts, List<@NotBlank String> tags,
			@Size(min = 3) @Pattern(regexp = "[a-z]+") String slug) {
	}

	static class Registrar {

		void register(@Valid Signup signup, @Min(1) int size) {
		}

	}

	private static List<ConstraintViolation<?>> violationsOf(Set<? extends ConstraintViolation<?>> found) {
		return new ArrayList<>(found);
	}

	@Test
	void nestedPropertiesKeepTheirFullPath() {
		Signup signup = new Signup(new Profile("not-an-email"), List.of(VALID, new Profile("bad")),
				List.of("ok", " "), null);

		List<FieldErrorItem> errors = ValidationErrorMapper
			.fromViolations(violationsOf(VALIDATOR.validate(signup)));

		assertThat(errors).extracting(FieldErrorItem::field)
			.containsExactlyInAnyOrder("profile.email", "contacts[1].email", "tags[1]");
	}

	@Test
	void methodAndParameterNamesAreDroppedUnlessTheParameterItselfFailed() throws Exception {
		Method register = Registrar.class.getDeclaredMethod("register", Signup.class, int.class);
		Signup signup = new Signup(new Profile("not-an-email"), List.of(), List.of(), null);

		Set<ConstraintViolation<Registrar>> violations = VALIDATOR.forExecutables()
			.validateParameters(new Registrar(), register, new Object[] { signup, 0 });

		assertThat(ValidationErrorMapper.fromViolations(violationsOf(violations))).extracting(FieldErrorItem::field)
			.containsExactlyInAnyOrder("profile.email", "size");
	}

	/** Bean Validation reports both rules in no fixed order; the code declared first in FieldErrorCode must win. */
	@Test
	void aFieldBreakingTwoRulesReportsTheEarlierDeclaredCodeInEitherOrder() {
		Signup signup = new Signup(VALID, List.of(), List.of(), "A1");
		List<ConstraintViolation<?>> violations = violationsOf(VALIDATOR.validate(signup));
		assertThat(violations).hasSize(2);

		List<ConstraintViolation<?>> reversed = new ArrayList<>(violations);
		Collections.reverse(reversed);

		for (List<ConstraintViolation<?>> order : List.of(violations, reversed)) {
			assertThat(ValidationErrorMapper.fromViolations(order)).singleElement().satisfies(error -> {
				assertThat(error.field()).isEqualTo("slug");
				assertThat(error.code()).isEqualTo(FieldErrorCode.MIN_LENGTH_NOT_REACHED);
				assertThat(error.message()).isEqualTo("Tối thiểu 3 ký tự.");
			});
		}
	}

	@Test
	void sameRuleAppliesToRequestBodyBindingErrors() {
		Signup signup = new Signup(VALID, List.of(), List.of(), "A1");
		BeanPropertyBindingResult errors = new BeanPropertyBindingResult(signup, "signup");
		new SpringValidatorAdapter(VALIDATOR).validate(signup, errors);

		assertThat(ValidationErrorMapper.fromErrors(errors)).singleElement()
			.satisfies(error -> assertThat(error.code()).isEqualTo(FieldErrorCode.MIN_LENGTH_NOT_REACHED));
	}

}
