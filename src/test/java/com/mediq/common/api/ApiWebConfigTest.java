package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = ApiWebConfigTest.EchoController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(ApiWebConfigTest.EchoController.class)
class ApiWebConfigTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JsonMapper applicationJsonMapper;

	private ResultActions postJson(String path, String json) throws Exception {
		return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
	}

	@Test
	void controllersAreServedUnderTheApiPrefixOnly() throws Exception {
		mvc.perform(get("/api/v1/echo/message")).andExpect(status().isOk());
		mvc.perform(get("/echo/message")).andExpect(status().isNotFound());
	}

	@Test
	void messageResponseShape() throws Exception {
		mvc.perform(get("/api/v1/echo/message"))
			.andExpect(content().json("{\"message\":\"Đã xong.\"}", JsonCompareMode.STRICT));
	}

	/** SRS 3.1.3.1: no envelope, empty values stay in the body, timestamps are UTC ending in Z. */
	@Test
	void successBodyIsTheResourceItselfAndKeepsEmptyValues() throws Exception {
		mvc.perform(get("/api/v1/echo/resource"))
			.andExpect(content().json("""
					{"displayName":"  as stored  ","bio":null,"tags":[],"createdAt":"2026-12-01T08:30:00Z"}""",
					JsonCompareMode.STRICT));
	}

	@Test
	void bodyStringsAreTrimmedIncludingNestedAndListValues() throws Exception {
		postJson("/api/v1/echo/body", """
				{"title":"\\t  Đau đầu \\n","tags":[" a ","b "],"nested":{"note":" x "},"password":"x"}""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.title").value("Đau đầu"))
			.andExpect(jsonPath("$.tags[0]").value("a"))
			.andExpect(jsonPath("$.tags[1]").value("b"))
			.andExpect(jsonPath("$.nested.note").value("x"));
	}

	/** Every field is trimmed, passwords included, so a password is stored and checked in the same form. */
	@Test
	void passwordsAreTrimmedLikeAnyOtherString() throws Exception {
		postJson("/api/v1/echo/body", """
				{"title":"abc","password":"  Secret@123  "}""")
			.andExpect(jsonPath("$.password").value("Secret@123"));
	}

	@Test
	void constraintsSeeTheTrimmedValue() throws Exception {
		postJson("/api/v1/echo/body", """
				{"title":"   ","password":"x"}""").andExpect(jsonPath("$.errors[0].code").value("BLANK"));
		postJson("/api/v1/echo/body", """
				{"title":"  ab  ","password":"x"}""")
			.andExpect(jsonPath("$.errors[0].code").value("MIN_LENGTH_NOT_REACHED"));
	}

	@Test
	void absentValuesStayNull() throws Exception {
		postJson("/api/v1/echo/body", """
				{"title":"abc","password":"x","nested":{"note":null}}""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.nested.note").isEmpty());
	}

	@Test
	void pathAndQueryValuesAreTrimmed() throws Exception {
		mvc.perform(get("/api/v1/echo/path/{id}", " abc ").queryParam("q", "  ho  "))
			.andExpect(jsonPath("$.id").value("abc"))
			.andExpect(jsonPath("$.q").value("ho"));
	}

	@Test
	void boundQueryObjectsAreTrimmedBeforeValidation() throws Exception {
		mvc.perform(get("/api/v1/echo/query").queryParam("keyword", "  ho  "))
			.andExpect(jsonPath("$.keyword").value("ho"));
		mvc.perform(get("/api/v1/echo/query").queryParam("keyword", "   "))
			.andExpect(jsonPath("$.errors[0].code").value("BLANK"));
	}

	@Test
	void jsonReadOutsideHttpIsNotTrimmed() {
		Nested value = applicationJsonMapper.readValue("{\"note\":\" x \"}", Nested.class);

		assertThat(value.note()).isEqualTo(" x ");
	}

	/** The contract declares types, so a wrong JSON type is INVALID_FORMAT (422), never silently converted. */
	@Test
	void wrongJsonTypesAreRejected() throws Exception {
		for (String json : List.of("""
				{"title":"abc","password":"x","hidden":"true"}""", """
				{"title":"abc","password":"x","hidden":1}""", """
				{"title":"abc","password":"x","days":"7"}""", """
				{"title":"abc","password":"x","days":1.5}""", """
				{"title":123,"password":"x"}""", """
				{"title":true,"password":"x"}""")) {
			postJson("/api/v1/echo/body", json).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
		}
	}

	@Test
	void correctTypesStillPass() throws Exception {
		postJson("/api/v1/echo/body", """
				{"title":"abc","password":"x","hidden":true,"days":7}""").andExpect(status().isOk());
	}

	record Nested(String note) {
	}

	record Body(@NotBlank @Size(min = 3) String title, List<String> tags, Nested nested, String password,
			Boolean hidden, Integer days) {
	}

	record Query(@NotBlank String keyword) {
	}

	record Resource(String displayName, String bio, List<String> tags, Instant createdAt) {
	}

	@RestController
	static class EchoController {

		@GetMapping("/echo/message")
		MessageResponse message() {
			return new MessageResponse("Đã xong.");
		}

		@GetMapping("/echo/resource")
		Resource resource() {
			return new Resource("  as stored  ", null, List.of(), Instant.parse("2026-12-01T08:30:00Z"));
		}

		@PostMapping("/echo/body")
		Body body(@Valid @RequestBody Body body) {
			return body;
		}

		@GetMapping("/echo/path/{id}")
		Map<String, String> path(@PathVariable String id, @RequestParam String q) {
			return Map.of("id", id, "q", q);
		}

		@GetMapping("/echo/query")
		Query query(@Valid Query query) {
			return query;
		}

	}

}
