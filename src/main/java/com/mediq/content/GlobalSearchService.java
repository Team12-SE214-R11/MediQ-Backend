package com.mediq.content;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.SearchHit;

/** {@code GET /search} (API-SOC-22): Vietnamese search without diacritics over content, doctors, users and tags. */
public interface GlobalSearchService {

	/**
	 * @param q the keywords, already trimmed and not blank
	 * @param category which kind of result; {@link SearchCategory#ALL} merges all kinds by relevance and lists only
	 *        the first {@value com.mediq.content.internal.GlobalSearchServiceImpl#MAX_MERGED_WINDOW} results: a page
	 *        beyond that is empty, with the real totals
	 */
	PaginationResponse<SearchHit> search(String q, SearchCategory category, PageQuery query);

}
