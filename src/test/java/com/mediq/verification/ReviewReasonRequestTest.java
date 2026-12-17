package com.mediq.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.mediq.verification.dto.ReviewReasonRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

/** The reason of reject and revoke is required and at most 1,000 characters (API-DV-09, API-DV-10). */
class ReviewReasonRequestTest {

	private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	@Test
	void aMissingOrBlankReasonIsInvalid() {
		assertThat(validator.validate(new ReviewReasonRequest(null))).hasSize(1);
		assertThat(validator.validate(new ReviewReasonRequest(""))).hasSize(1);
		assertThat(validator.validate(new ReviewReasonRequest("   "))).hasSize(1);
	}

	@Test
	void aReasonOfExactlyTheLimitIsValidAndOneMoreIsNot() {
		assertThat(validator.validate(new ReviewReasonRequest("a".repeat(1000)))).isEmpty();
		assertThat(validator.validate(new ReviewReasonRequest("a".repeat(1001)))).hasSize(1);
	}

}
