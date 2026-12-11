package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;

/**
 * One question or article of {@code GET /tags/{tagId}/contents} (API-SOC-23), newest first. {@code score} is null for
 * a question, which cannot be voted on (BR-18). The schema is closed, so there is no {@code updatedAt}.
 */
public record TagContentItem(ContentType contentType, UUID id, String title, String excerpt, AuthorSummary author,
		List<TagSummary> tags, String thumbnailUrl, int commentCount, Integer score, boolean edited,
		boolean bookmarked, Instant createdAt) {

	public enum ContentType {
		QUESTION,
		ARTICLE
	}

}
