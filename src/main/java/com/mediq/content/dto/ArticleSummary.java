package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.content.MyVote;

/** One item of the article feed (API-SOC-09). */
public record ArticleSummary(UUID id, String title, String excerpt, AuthorSummary author, List<TagSummary> tags,
		String thumbnailUrl, int upvoteCount, int downvoteCount, int score, MyVote myVote, int commentCount,
		boolean edited, boolean bookmarked, Instant createdAt, Instant updatedAt) {
}
