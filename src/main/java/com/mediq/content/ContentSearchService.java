package com.mediq.content;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.SearchHit;

/**
 * Vietnamese full-text search over active questions and articles (REQ-SOC-018): PostgreSQL {@code tsvector} with
 * {@code unaccent}, so "tang huyet ap" finds "Tăng huyết áp", plus partial title matches through {@code pg_trgm}.
 * {@code GET /search} merges these results with doctors, users and tags, which live in other modules, so that
 * controller belongs to a layer above this one.
 */
public interface ContentSearchService {

	/** Hits ordered by relevance, then newest first. */
	PaginationResponse<SearchHit> searchQuestions(String q, PageQuery query);

	PaginationResponse<SearchHit> searchArticles(String q, PageQuery query);

}
