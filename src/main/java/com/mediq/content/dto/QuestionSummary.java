package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;

/** One item of the question feed (API-SOC-04). Absent values are sent as {@code null}, never omitted. */
public record QuestionSummary(UUID id, String title, String excerpt, AuthorSummary author, List<TagSummary> tags,
		String thumbnailUrl, int commentCount, boolean edited, boolean bookmarked, Instant createdAt,
		Instant updatedAt) {
}
