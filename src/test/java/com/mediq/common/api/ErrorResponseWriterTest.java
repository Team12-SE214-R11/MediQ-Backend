package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.mock.web.MockHttpServletResponse;

class ErrorResponseWriterTest {

	private final ErrorResponseWriter writer = new ErrorResponseWriter(JsonMapper.builder().build());

	@Test
	void writesTheSharedErrorBodyOutsideSpringMvc() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		writer.write(response, CommonErrorCode.TOKEN_REVOKED);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(response.getContentType()).startsWith("application/json").containsIgnoringCase("UTF-8");
		assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
		assertThat(response.getContentAsString(StandardCharsets.UTF_8))
			.contains("\"status\":401", "\"code\":\"TOKEN_REVOKED\"", "\"errors\":null", "\"details\":null",
					CommonErrorCode.TOKEN_REVOKED.defaultMessage());
	}

	@Test
	void validationErrorNeedsAtLeastOneField() {
		assertThatIllegalArgumentException().isThrownBy(() -> AppException.validation(List.of()));
	}

}
