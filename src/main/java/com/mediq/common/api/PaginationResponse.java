package com.mediq.common.api;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/**
 * Body of an offset-paged list (OpenAPI {@code PaginationResponse}, SRS 3.1.4.3).
 *
 * <p>Usage: {@code return PaginationResponse.from(repository.findAll(query.toPageable(sort)), AccountSummary::from);}
 *
 * @param items at most {@code size} items; empty when {@code page} is beyond {@code totalPages}
 * @param page the requested page, counted from 1
 * @param size the requested page size
 * @param totalItems number of items in the whole list
 * @param totalPages number of pages; 0 when the list is empty
 */
public record PaginationResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

	public static <T> PaginationResponse<T> from(Page<T> page) {
		return from(page, Function.identity());
	}

	public static <S, T> PaginationResponse<T> from(Page<S> page, Function<S, T> toItem) {
		return new PaginationResponse<>(page.getContent().stream().map(toItem).toList(), page.getNumber() + 1,
				page.getSize(), page.getTotalElements(), page.getTotalPages());
	}

}
