package com.mediq.common.api;

import java.util.List;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Body of a cursor-paged list (OpenAPI {@code CursorPaginationResponse}, SRS 3.1.4.3). {@code nextCursor} and
 * {@code totalItems} are always present in the JSON, as {@code null} when they do not apply.
 *
 * <p>Usage: load {@link CursorQuery#fetchSize()} rows that come after {@link CursorQuery#after()} in
 * {@code (createdAt, id)} order, then
 * <pre>{@code
 * return CursorPaginationResponse.of(rows, query, QuestionSummary::from,
 *         row -> new Cursor(row.getCreatedAt(), row.getId()));
 * }</pre>
 *
 * @param items at most {@code size} items
 * @param size the requested page size (not the number of items returned)
 * @param nextCursor pass it as {@code cursor} to get the next page; {@code null} on the last page
 * @param hasMore whether another page exists
 * @param totalItems total number of items, only when it is cheap to compute
 */
@JsonInclude(value = JsonInclude.Include.ALWAYS, content = JsonInclude.Include.ALWAYS)
public record CursorPaginationResponse<T>(List<T> items, int size, String nextCursor, boolean hasMore,
		Long totalItems) {

	/**
	 * @param fetched the rows loaded with {@link CursorQuery#fetchSize()}: up to {@code size + 1}, in page order
	 * @param toItem converts a row to the item sent to the client
	 * @param toCursor position of a row; applied to the last row of the page when another page exists
	 */
	public static <E, T> CursorPaginationResponse<T> of(List<E> fetched, CursorQuery query, Function<E, T> toItem,
			Function<E, Cursor> toCursor) {
		int size = query.size();
		if (fetched.size() > query.fetchSize()) {
			throw new IllegalArgumentException(
					"Expected at most %d rows but got %d".formatted(query.fetchSize(), fetched.size()));
		}
		boolean hasMore = fetched.size() > size;
		List<E> pageRows = hasMore ? fetched.subList(0, size) : fetched;
		String nextCursor = hasMore ? toCursor.apply(pageRows.get(size - 1)).encode() : null;
		return new CursorPaginationResponse<>(pageRows.stream().map(toItem).toList(), size, nextCursor, hasMore,
				null);
	}

	public CursorPaginationResponse<T> withTotalItems(long totalItems) {
		return new CursorPaginationResponse<>(items, size, nextCursor, hasMore, totalItems);
	}

}
