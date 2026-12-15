package com.mediq.content;

import java.util.UUID;

import com.mediq.common.api.CursorQuery;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.TagContentsResponse;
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
	 * Active questions and articles that carry the tag, newest first, as one cursor-paged feed (API-SOC-23). A tag
	 * that an Admin deleted still lists the contents that were filed under it (BR-17).
	 *
	 * @param viewerId the caller; decides {@code bookmarked}
	 * @param filter which kind of content to list
	 * @throws com.mediq.common.api.AppException 404 {@code NOT_FOUND} only when no such tag ever existed
	 */
	TagContentsResponse contents(UUID viewerId, UUID tagId, TagContentFilter filter, CursorQuery query);

	/** Creates a new active specialty tag after enforcing case-insensitive uniqueness among non-deleted tags. */
	TagView createTag(String name);

	/** Soft-deletes an active tag so it can no longer be selected while existing content retains its link. */
	void deleteTag(UUID tagId);

	/** Minimal tag projection exposed across module boundaries. */
	record TagView(UUID id, String name) {
	}

}
