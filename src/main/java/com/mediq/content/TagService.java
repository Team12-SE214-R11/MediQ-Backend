package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.TagContentItem;
import com.mediq.content.dto.TagItem;

/** Read side of the specialty tags (API-SOC-11); creating and deleting tags belongs to {@code moderation}. */
public interface TagService {

	/**
	 * Active tags by name, with the number of active contents each carries.
	 *
	 * @param q optional name filter, ignoring case and diacritics; null or blank for all tags
	 */
	PaginationResponse<TagItem> list(String q, PageQuery query);

	/**
	 * Active questions and articles that carry the tag, newest first, as one cursor-paged feed.
	 *
	 * @throws com.mediq.common.api.AppException 404 {@code NOT_FOUND} when the tag does not exist or was deleted
	 */
	CursorPaginationResponse<TagContentItem> contents(UUID tagId, CursorQuery query);

}
