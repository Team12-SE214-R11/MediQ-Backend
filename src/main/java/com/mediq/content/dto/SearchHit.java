package com.mediq.content.dto;

import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;

/** A question or article found by full-text search (API-SOC-22, categories QUESTIONS and ARTICLES). */
public record SearchHit(ResultType resultType, UUID id, double relevanceScore, String title, String excerpt,
		AuthorSummary author, List<TagSummary> tags) {

	public enum ResultType {
		QUESTION,
		ARTICLE
	}

}
