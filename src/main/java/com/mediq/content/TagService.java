package com.mediq.content;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.TagItem;

/** Read side of the specialty tags (API-SOC-11); creating and deleting tags belongs to {@code moderation}. */
public interface TagService {

	/**
	 * Active tags by name, with the number of active contents each carries.
	 *
	 * @param q optional name filter, ignoring case and diacritics; null or blank for all tags
	 */
	PaginationResponse<TagItem> list(String q, PageQuery query);

}
