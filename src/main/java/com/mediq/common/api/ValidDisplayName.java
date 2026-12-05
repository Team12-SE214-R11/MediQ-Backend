package com.mediq.common.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/** Validates {@code displayName} characters against {@code auth.yaml} / UC-AUTH-001 rules. */
@Documented
@Constraint(validatedBy = DisplayNameValidator.class)
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT })
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidDisplayName {

	String message() default "INVALID_FORMAT";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

}
