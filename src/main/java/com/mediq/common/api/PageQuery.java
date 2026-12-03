package com.mediq.common.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Query parameters of an offset-paged list (Admin lists, search, tags, history). Declare it as
 * {@code @Valid PageQuery query}; a {@code page} below 1 or a {@code size} outside 1 to 20 is rejected with 422
 * {@code OUT_OF_RANGE}, and a value that is not a number with {@code INVALID_FORMAT}.
 *
 * <p>The API counts pages from 1, Spring Data from 0: always go through {@link #toPageable(Sort)}.
 *
 * @param page page number from 1, 1 when absent
 * @param size page size, 20 when absent
 */
public record PageQuery(@Min(1) Integer page, @Min(1) @Max(PageQuery.MAX_SIZE) Integer size) {

	public static final int DEFAULT_SIZE = 20;

	/** The largest page any list may return (NFR-01.3). */
	public static final int MAX_SIZE = 20;

	public PageQuery {
		page = page == null ? 1 : page;
		size = size == null ? DEFAULT_SIZE : size;
	}

	public Pageable toPageable(Sort sort) {
		return PageRequest.of(page - 1, size, sort);
	}

	public Pageable toPageable() {
		return toPageable(Sort.unsorted());
	}

}
