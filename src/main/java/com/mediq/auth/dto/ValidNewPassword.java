package com.mediq.auth.dto;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/** Enforces NFR-04.2 password policy and emits {@code PASSWORD_POLICY_VIOLATION}. */
@Documented
@Constraint(validatedBy = NewPasswordValidator.class)
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT })
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidNewPassword {

	String message() default "PASSWORD_POLICY_VIOLATION";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

}
