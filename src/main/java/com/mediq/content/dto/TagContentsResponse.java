package com.mediq.content.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mediq.common.api.CursorPaginationResponse;

/**
 * Body of {@code GET /tags/{tagId}/contents}: the cursor page of {@link CursorPaginationResponse} plus the tag that
 * was browsed. {@code nextCursor} and {@code totalItems} are sent as {@code null} when they do not apply.
 */
@JsonInclude(value = JsonInclude.Include.ALWAYS, content = JsonInclude.Include.ALWAYS)
public record TagContentsResponse(TagSummary tag, List<TagContentItem> items, int size, String nextCursor,
		boolean hasMore, Long totalItems) {

	public static TagContentsResponse of(TagSummary tag, CursorPaginationResponse<TagContentItem> page) {
		return new TagContentsResponse(tag, page.items(), page.size(), page.nextCursor(), page.hasMore(),
				page.totalItems());
	}

}
