package com.mediq.common.api;

import java.util.Optional;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Query parameters of a cursor-paged list (feeds, comments, notifications, bookmarks). Declare it as
 * {@code @Valid CursorQuery query}; a {@code size} outside 1 to 20 is rejected with 422 {@code OUT_OF_RANGE}.
 *
 * @param cursor opaque value from the previous page's {@code nextCursor}; absent or blank for the first page
 * @param size page size, 20 when absent
 */
public record CursorQuery(String cursor, @Min(1) @Max(PageQuery.MAX_SIZE) Integer size) {

	public CursorQuery {
		cursor = cursor == null || cursor.isBlank() ? null : cursor;
		size = size == null ? PageQuery.DEFAULT_SIZE : size;
	}

	/** The decoded position, empty for the first page. A malformed value fails with 422 on {@code cursor}. */
	public Optional<Cursor> after() {
		return cursor == null ? Optional.empty() : Optional.of(Cursor.decode(cursor));
	}

	/** How many rows to load: one more than the page, so that {@link CursorPaginationResponse} can tell there is more. */
	public int fetchSize() {
		return size + 1;
	}

}
