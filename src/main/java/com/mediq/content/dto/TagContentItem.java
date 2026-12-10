package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;

/** One question or article of {@code GET /tags/{tagId}/contents}, newest first. */
public record TagContentItem(ContentType contentType, UUID id, String title, String excerpt, AuthorSummary author,
		List<TagSummary> tags, Instant createdAt, Instant updatedAt) {

	public enum ContentType {
		QUESTION,
		ARTICLE
	}

}
