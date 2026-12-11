package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.ImageInfo;
import com.mediq.content.MyVote;
import com.mediq.content.entity.ContentStatus;

/**
 * Response of API-SOC-06, API-SOC-07 and API-SOC-10. {@code authorSpecialty} is null once the author is no longer a
 * verified doctor (BR-05).
 */
public record ArticleDetail(UUID id, String title, String body, ContentStatus status, AuthorSummary author,
		String authorSpecialty, List<TagSummary> tags, List<ImageInfo> images, int upvoteCount, int downvoteCount,
		int score, MyVote myVote, int commentCount, int revisionCount, boolean edited, boolean bookmarked,
		Instant createdAt, Instant updatedAt) {
}
