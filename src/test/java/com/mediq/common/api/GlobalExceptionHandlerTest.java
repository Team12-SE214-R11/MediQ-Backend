package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.auth.AuthErrorCode;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

@WebMvcTest(controllers = GlobalExceptionHandlerTest.ProbeController.class)
@AutoConfigureMockMvc(addFilters = false)
@ExtendWith(OutputCaptureExtension.class)
@Import(GlobalExceptionHandlerTest.ProbeController.class)
class GlobalExceptionHandlerTest {

	@Autowired
	private MockMvc mvc;

	private ResultActions postBody(String json) throws Exception {
		return mvc.perform(post("/api/v1/probe/body").contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private static ResultActions expectError(ResultActions result, int httpStatus, String code) throws Exception {
		return result.andExpect(status().is(httpStatus))
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
			.andExpect(jsonPath("$.status").value(httpStatus))
			.andExpect(jsonPath("$.code").value(code))
			.andExpect(jsonPath("$.message").isNotEmpty())
			.andExpect(jsonPath("$.timestamp").value(matchesPattern("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z")));
	}

	private static ResultActions expectFieldError(ResultActions result, String field, String code) throws Exception {
		return expectError(result, 422, "VALIDATION_FAILED")
			.andExpect(jsonPath("$.errors.length()").value(1))
			.andExpect(jsonPath("$.errors[0].field").value(field))
			.andExpect(jsonPath("$.errors[0].code").value(code))
			.andExpect(jsonPath("$.errors[0].message").isNotEmpty());
	}

	// --- business exceptions -------------------------------------------------------------------------------------

	@Test
	void businessErrorKeepsNullFields() throws Exception {
		expectError(mvc.perform(get("/api/v1/probe/not-found")), 404, "NOT_FOUND")
			.andExpect(content().string(containsString("\"errors\":null")))
			.andExpect(content().string(containsString("\"details\":null")));
	}

	@Test
	void businessErrorCarriesDetailsIncludingNullValues() throws Exception {
		expectError(mvc.perform(get("/api/v1/probe/suspended")), 403, "ACCOUNT_SUSPENDED")
			.andExpect(content().string(containsString("\"details\":{\"suspendedUntil\":null}")));
	}

	@Test
	void serviceValidationErrorUsesTheGivenFieldCode() throws Exception {
		expectFieldError(mvc.perform(get("/api/v1/probe/password")), "password", "PASSWORD_POLICY_VIOLATION");
	}

	// --- request body --------------------------------------------------------------------------------------------

	@Test
	void validBodyPasses() throws Exception {
		postBody("""
				{"title":"abc","kind":"A","tags":["x"],"nested":{"code":"123456"}}""").andExpect(status().isOk());
	}

	@Test
	void missingFieldIsRequiredEvenWhenAnnotatedNotBlank() throws Exception {
		expectFieldError(postBody("""
				{"kind":"A","tags":["x"]}"""), "title", "REQUIRED");
	}

	@Test
	void blankFieldReportsOneErrorPerField() throws Exception {
		// Breaks both @NotBlank and @Size(min = 3).
		expectFieldError(postBody("""
				{"title":" ","kind":"A","tags":["x"]}"""), "title", "BLANK");
	}

	@Test
	void tooShortAndTooLongText() throws Exception {
		expectFieldError(postBody("""
				{"title":"ab","kind":"A","tags":["x"]}"""), "title", "MIN_LENGTH_NOT_REACHED")
			.andExpect(jsonPath("$.errors[0].message").value("Tối thiểu 3 ký tự."));
		expectFieldError(postBody("""
				{"title":"abcdefghijk","kind":"A","tags":["x"]}"""), "title", "MAX_LENGTH_EXCEEDED")
			.andExpect(jsonPath("$.errors[0].message").value("Tối đa 10 ký tự."));
	}

	@Test
	void collectionSizeLimits() throws Exception {
		expectFieldError(postBody("""
				{"title":"abc","kind":"A","tags":[]}"""), "tags", "REQUIRED");
		expectFieldError(postBody("""
				{"title":"abc","kind":"A","tags":["1","2","3"]}"""), "tags", "TOO_MANY_ITEMS");
	}

	@Test
	void customMessageAndNestedFieldPathAreKept() throws Exception {
		expectFieldError(postBody("""
				{"title":"abc","kind":"A","tags":["x"],"nested":{"code":"12"}}"""), "nested.code", "INVALID_FORMAT")
			.andExpect(jsonPath("$.errors[0].message").value("Mã phải gồm đúng 6 chữ số."));
	}

	@Test
	void unknownEnumValueIsAFieldError() throws Exception {
		expectFieldError(postBody("""
				{"title":"abc","kind":"Z","tags":["x"]}"""), "kind", "INVALID_FORMAT");
	}

	@Test
	void wrongValueInsideAnArrayReportsItsIndex() throws Exception {
		expectFieldError(postBody("""
				{"title":"abc","kind":"A","tags":["x",{}]}"""), "tags[1]", "INVALID_FORMAT");
	}

	@Test
	void brokenOrMissingBodyIsMalformed() throws Exception {
		expectError(postBody("{\"title\":"), 400, "MALFORMED_REQUEST");
		expectError(postBody("[]"), 400, "MALFORMED_REQUEST");
		expectError(mvc.perform(post("/api/v1/probe/body").contentType(MediaType.APPLICATION_JSON)), 400,
				"MALFORMED_REQUEST");
	}

	@Test
	void unsupportedContentTypeIsMalformed() throws Exception {
		expectError(mvc.perform(post("/api/v1/probe/body").contentType(MediaType.TEXT_PLAIN).content("x")), 400,
				"MALFORMED_REQUEST");
	}

	@Test
	void bodyAndParameterConstraintsTogetherAreReported() throws Exception {
		expectFieldError(mvc.perform(post("/api/v1/probe/body-and-param?size=1").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"kind":"A","tags":["x"]}""")), "title", "REQUIRED");
	}

	// --- parameters ----------------------------------------------------------------------------------------------

	@Test
	void parameterOutOfRangeUsesTheClientFacingName() throws Exception {
		expectFieldError(mvc.perform(get("/api/v1/probe/page?size=21")), "size", "OUT_OF_RANGE");
		expectFieldError(mvc.perform(get("/api/v1/probe/page?size=1&p=0")), "p", "OUT_OF_RANGE");
	}

	@Test
	void malformedUuidIsAFieldError() throws Exception {
		expectFieldError(mvc.perform(get("/api/v1/probe/users/not-a-uuid")), "userId", "INVALID_FORMAT");
	}

	@Test
	void missingParameterIsRequired() throws Exception {
		expectFieldError(mvc.perform(get("/api/v1/probe/page")), "size", "REQUIRED");
	}

	@Test
	void missingHeaderIsMalformed() throws Exception {
		expectError(mvc.perform(get("/api/v1/probe/header")), 400, "MALFORMED_REQUEST");
	}

	@Test
	void serviceLevelConstraintViolation() throws Exception {
		expectFieldError(mvc.perform(get("/api/v1/probe/violation")), "code", "INVALID_FORMAT");
	}

	// --- uploads -------------------------------------------------------------------------------------------------

	@Test
	void missingFilePartIsRequired() throws Exception {
		expectFieldError(mvc.perform(multipart("/api/v1/probe/upload")), "file", "REQUIRED");
	}

	@Test
	void oversizedUpload() throws Exception {
		expectFieldError(mvc.perform(get("/api/v1/probe/too-large")), "file", "FILE_TOO_LARGE");
	}

	// --- routing and unexpected failures -------------------------------------------------------------------------

	@Test
	void unknownPath() throws Exception {
		expectError(mvc.perform(get("/api/v1/probe/does-not-exist")), 404, "NOT_FOUND");
	}

	@Test
	void unsupportedMethodCountsAsAnUnknownRoute() throws Exception {
		expectError(mvc.perform(post("/api/v1/probe/not-found")), 404, "NOT_FOUND");
	}

	@Test
	void dataIntegrityViolationLeaksNeitherToTheClientNorToTheLog(CapturedOutput output) throws Exception {
		expectError(mvc.perform(get("/api/v1/probe/duplicate")), 500, "INTERNAL_ERROR")
			.andExpect(content().string(not(containsString("user1@example.test"))));

		assertThat(output).contains("constraint: uq_accounts_email_active", "SQLState: 23505")
			.doesNotContain("user1@example.test");
	}

	@Test
	void unexpectedExceptionDoesNotLeakItsMessage() throws Exception {
		expectError(mvc.perform(get("/api/v1/probe/boom")), 500, "INTERNAL_ERROR")
			.andExpect(content().string(not(containsString("secret"))));
	}

	enum Kind {

		A, B

	}

	record Nested(@Pattern(regexp = "\\d{6}", message = "Mã phải gồm đúng 6 chữ số.") String code) {
	}

	record Body(@NotBlank @Size(min = 3, max = 10) String title, @NotNull Kind kind,
			@NotEmpty @Size(max = 2) List<String> tags, @Valid Nested nested) {
	}

	@RestController
	static class ProbeController {

		private final Validator validator;

		ProbeController(Validator validator) {
			this.validator = validator;
		}

		@GetMapping("/probe/not-found")
		void notFound() {
			throw AppException.notFound();
		}

		@GetMapping("/probe/suspended")
		void suspended() {
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("suspendedUntil", null);
			throw AppException.withDetails(AuthErrorCode.ACCOUNT_SUSPENDED, details);
		}

		@GetMapping("/probe/password")
		void password() {
			throw AppException.validation("password", FieldErrorCode.PASSWORD_POLICY_VIOLATION);
		}

		@PostMapping("/probe/body")
		void body(@Valid @RequestBody Body body) {
		}

		@PostMapping("/probe/body-and-param")
		void bodyAndParam(@Valid @RequestBody Body body, @RequestParam @Min(1) int size) {
		}

		@GetMapping("/probe/page")
		void page(@RequestParam @Min(1) @Max(20) int size,
				@RequestParam(name = "p", defaultValue = "1") @Min(1) int page) {
		}

		@GetMapping("/probe/users/{userId}")
		void user(@PathVariable UUID userId) {
		}

		@GetMapping("/probe/header")
		void header(@RequestHeader("X-Probe") String probe) {
		}

		@GetMapping("/probe/violation")
		void violation() {
			throw new ConstraintViolationException(validator.validate(new Nested("x")));
		}

		@PostMapping("/probe/upload")
		void upload(@RequestPart("file") MultipartFile file) {
		}

		@GetMapping("/probe/too-large")
		void tooLarge() {
			throw new MaxUploadSizeExceededException(10);
		}

		@GetMapping("/probe/duplicate")
		void duplicate() {
			SQLException sql = new SQLException("Key (email)=(user1@example.test) already exists.", "23505");
			throw new DataIntegrityViolationException(sql.getMessage(),
					new org.hibernate.exception.ConstraintViolationException(sql.getMessage(), sql,
							"uq_accounts_email_active"));
		}

		@GetMapping("/probe/boom")
		void boom() {
			throw new IllegalStateException("secret internal detail");
		}

	}

}
