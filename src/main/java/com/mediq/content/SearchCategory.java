package com.mediq.content;

/** The {@code category} filter of {@code GET /search}; {@code ALL} merges the other four by relevance. */
public enum SearchCategory {

	ALL,
	QUESTIONS,
	ARTICLES,
	DOCTORS,
	TAGS

}
