package com.mediq.common.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import jakarta.validation.Valid;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Checks the list parameters as a client sends them, through the real binding, validation and error handling. */
@WebMvcTest(controllers = PagingParametersWebTest.ListController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PagingParametersWebTest.ListController.class)
class PagingParametersWebTest {

	private static final Instant BASE = Instant.parse("2026-12-02T08:30:00Z");

	@Autowired
	private MockMvc mvc;

	private ResultActions rejected(String url, String field, String code) throws Exception {
		return mvc.perform(get(url))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors.length()").value(1))
			.andExpect(jsonPath("$.errors[0].field").value(field))
			.andExpect(jsonPath("$.errors[0].code").value(code));
	}

	// --- offset ----------------------------------------------------------------------------------------------------

	@Test
	void offsetDefaultsToTheFirstPageOfTwenty() throws Exception {
		mvc.perform(get("/api/v1/probe/offset"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.page").value(1))
			.andExpect(jsonPath("$.size").value(20));
	}

	@Test
	void offsetEchoesTheRequestedPage() throws Exception {
		mvc.perform(get("/api/v1/probe/offset?page=3&size=5"))
			.andExpect(content().json("""
					{"items":["a","b"],"page":3,"size":5,"totalItems":41,"totalPages":9}""", JsonCompareMode.STRICT));
	}

	@Test
	void offsetRejectsOutOfRangeValues() throws Exception {
		rejected("/api/v1/probe/offset?size=21", "size", "OUT_OF_RANGE");
		rejected("/api/v1/probe/offset?size=0", "size", "OUT_OF_RANGE");
		rejected("/api/v1/probe/offset?page=0", "page", "OUT_OF_RANGE");
		rejected("/api/v1/probe/offset?page=-1", "page", "OUT_OF_RANGE");
	}

	@Test
	void offsetRejectsValuesThatAreNotNumbers() throws Exception {
		rejected("/api/v1/probe/offset?size=abc", "size", "INVALID_FORMAT");
		rejected("/api/v1/probe/offset?page=1.5", "page", "INVALID_FORMAT");
	}

	// --- cursor ----------------------------------------------------------------------------------------------------

	@Test
	void cursorFirstPageNeedsNoCursor() throws Exception {
		mvc.perform(get("/api/v1/probe/cursor?size=2"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.size").value(2))
			.andExpect(jsonPath("$.hasMore").value(true))
			.andExpect(jsonPath("$.nextCursor").isNotEmpty());
	}

	@Test
	void cursorBlankValueMeansTheFirstPage() throws Exception {
		mvc.perform(get("/api/v1/probe/cursor?cursor=&size=2")).andExpect(status().isOk());
	}

	@Test
	void aReturnedCursorIsAcceptedBackAndRoundTrips() throws Exception {
		String next = new Cursor(BASE, new UUID(0L, 7)).encode();

		mvc.perform(get("/api/v1/probe/cursor?size=2&cursor=" + next))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0]").value("7/0"));
	}

	@Test
	void cursorRejectsAMalformedCursorAndOutOfRangeSize() throws Exception {
		rejected("/api/v1/probe/cursor?cursor=garbage!", "cursor", "INVALID_FORMAT");
		rejected("/api/v1/probe/cursor?size=21", "size", "OUT_OF_RANGE");
		rejected("/api/v1/probe/cursor?size=0", "size", "OUT_OF_RANGE");
	}

	@Test
	void theLastPageKeepsNullFieldsInTheJson() throws Exception {
		mvc.perform(get("/api/v1/probe/cursor?size=5"))
			.andExpect(content().json("""
					{"items":["start/0","start/1"],"size":5,"nextCursor":null,"hasMore":false,"totalItems":null}""",
					JsonCompareMode.STRICT));
	}

	@RestController
	static class ListController {

		@GetMapping("/probe/offset")
		PaginationResponse<String> offset(@Valid PageQuery query) {
			return PaginationResponse.from(new PageImpl<>(List.of("a", "b"), query.toPageable(), 41));
		}

		/** Size 5 simulates the last page (only 2 rows left); any other size finds plenty of rows. */
		@GetMapping("/probe/cursor")
		CursorPaginationResponse<String> cursor(@Valid CursorQuery query) {
			String after = query.after().map(cursor -> String.valueOf(cursor.id().getLeastSignificantBits()))
				.orElse("start");
			int available = query.size() == 5 ? 2 : 50;
			List<Integer> rows = IntStream.range(0, Math.min(available, query.fetchSize())).boxed().toList();
			return CursorPaginationResponse.of(rows, query, n -> after + "/" + n,
					n -> new Cursor(BASE.minusSeconds(n), new UUID(0L, n)));
		}

	}

}
