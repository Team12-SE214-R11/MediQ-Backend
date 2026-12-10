package com.mediq.content;

/** The {@code contentType} filter of {@code GET /tags/{tagId}/contents}; {@code ALL} is the default. */
public enum TagContentFilter {

	ALL,
	QUESTION,
	ARTICLE;

	public boolean includesQuestions() {
		return this != ARTICLE;
	}

	public boolean includesArticles() {
		return this != QUESTION;
	}

}
