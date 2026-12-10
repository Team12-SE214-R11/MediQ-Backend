package com.mediq.content.dto;

import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;

/**
 * One result of {@code GET /search} (API-SOC-22). A question or article carries its author and tags. A doctor
 * ({@code id} is the account id) has the display name as {@code title} and "title · specialty · workplace" as
 * {@code excerpt}. A tag has only its name.
 */
public record SearchHit(ResultType resultType, UUID id, double relevanceScore, String title, String excerpt,
		AuthorSummary author, List<TagSummary> tags) {

	public enum ResultType {
		QUESTION,
		ARTICLE,
		DOCTOR,
		TAG
	}

}
