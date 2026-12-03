package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CursorPaginationResponseTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final Instant BASE = Instant.parse("2026-12-02T08:30:00Z");

	private static List<Integer> rows(int count) {
		return IntStream.range(0, count).boxed().toList();
	}

	private static Cursor cursorOf(int row) {
		return new Cursor(BASE.minusSeconds(row), new UUID(0L, row));
	}

	@Test
	void anExtraRowMeansThereIsMoreAndTheCursorPointsAtTheLastReturnedRow() {
		CursorQuery query = new CursorQuery(null, 3);
		assertThat(query.fetchSize()).isEqualTo(4);

		CursorPaginationResponse<String> response = CursorPaginationResponse.of(rows(4), query, n -> "row" + n,
				CursorPaginationResponseTest::cursorOf);

		assertThat(response.items()).containsExactly("row0", "row1", "row2");
		assertThat(response.size()).isEqualTo(3);
		assertThat(response.hasMore()).isTrue();
		assertThat(Cursor.decode(response.nextCursor())).isEqualTo(cursorOf(2));
	}

	@Test
	void aFullPageWithoutAnExtraRowIsTheLastPage() {
		CursorPaginationResponse<Integer> response = CursorPaginationResponse.of(rows(3), new CursorQuery(null, 3),
				n -> n, CursorPaginationResponseTest::cursorOf);

		assertThat(response.items()).hasSize(3);
		assertThat(response.hasMore()).isFalse();
		assertThat(response.nextCursor()).isNull();
	}

	@Test
	void anEmptyResultKeepsEveryField() throws Exception {
		CursorPaginationResponse<Integer> response = CursorPaginationResponse.of(List.<Integer>of(),
				new CursorQuery(null, null), n -> n, CursorPaginationResponseTest::cursorOf);

		assertThat(JSON.writeValueAsString(response))
			.isEqualTo("{\"items\":[],\"size\":20,\"nextCursor\":null,\"hasMore\":false,\"totalItems\":null}");
	}

	@Test
	void theTotalIsOptional() {
		CursorPaginationResponse<Integer> response = CursorPaginationResponse
			.of(rows(2), new CursorQuery(null, 5), n -> n, CursorPaginationResponseTest::cursorOf)
			.withTotalItems(2);

		assertThat(response.totalItems()).isEqualTo(2);
	}

	@Test
	void loadingMoreRowsThanRequestedIsAProgrammingError() {
		assertThatIllegalArgumentException().isThrownBy(() -> CursorPaginationResponse.of(rows(6),
				new CursorQuery(null, 3), n -> n, CursorPaginationResponseTest::cursorOf));
	}

	@Test
	void queryNormalisesAbsentAndBlankValues() {
		CursorQuery blank = new CursorQuery("   ", null);

		assertThat(blank.cursor()).isNull();
		assertThat(blank.size()).isEqualTo(20);
		assertThat(blank.after()).isEmpty();
		assertThat(new CursorQuery(cursorOf(1).encode(), 5).after()).contains(cursorOf(1));
	}

}
