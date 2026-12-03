package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class PaginationResponseTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Test
	void pagesAreCountedFromOneAndCarryTotals() {
		PageQuery query = new PageQuery(2, 5);
		Page<String> page = new PageImpl<>(List.of("a", "b", "c", "d", "e"), query.toPageable(), 12);

		PaginationResponse<String> response = PaginationResponse.from(page);

		assertThat(response.page()).isEqualTo(2);
		assertThat(response.size()).isEqualTo(5);
		assertThat(response.totalItems()).isEqualTo(12);
		assertThat(response.totalPages()).isEqualTo(3);
		assertThat(response.items()).containsExactly("a", "b", "c", "d", "e");
	}

	@Test
	void anEmptyListHasZeroPagesAndStillAnItemsArray() throws Exception {
		Page<String> page = new PageImpl<>(List.of(), new PageQuery(null, null).toPageable(), 0);

		assertThat(JSON.writeValueAsString(PaginationResponse.from(page)))
			.isEqualTo("{\"items\":[],\"page\":1,\"size\":20,\"totalItems\":0,\"totalPages\":0}");
	}

	@Test
	void aPageBeyondTheEndIsEmptyWithoutBeingAnError() {
		Page<String> page = new PageImpl<>(List.of(), PageRequest.of(9, 20), 85);

		PaginationResponse<String> response = PaginationResponse.from(page);

		assertThat(response.items()).isEmpty();
		assertThat(response.page()).isEqualTo(10);
		assertThat(response.totalItems()).isEqualTo(85);
		assertThat(response.totalPages()).isEqualTo(5);
	}

	@Test
	void itemsAreConvertedToTheirResponseType() {
		Page<Integer> page = new PageImpl<>(List.of(1, 2), PageRequest.of(0, 20), 2);

		assertThat(PaginationResponse.from(page, n -> "item-" + n).items()).containsExactly("item-1", "item-2");
	}

	@Test
	void queryDefaultsAndPageableConversion() {
		PageQuery defaults = new PageQuery(null, null);

		assertThat(defaults.page()).isEqualTo(1);
		assertThat(defaults.size()).isEqualTo(20);
		assertThat(new PageQuery(3, 10).toPageable().getOffset()).isEqualTo(20);
		assertThat(new PageQuery(Integer.MAX_VALUE, 20).toPageable().getOffset())
			.isEqualTo((Integer.MAX_VALUE - 1L) * 20);
	}

}
