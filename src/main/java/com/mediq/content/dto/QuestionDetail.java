package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.ImageInfo;
import com.mediq.content.entity.ContentStatus;

/** Response of API-SOC-01, API-SOC-02 and API-SOC-05. */
public record QuestionDetail(UUID id, String title, String body, ContentStatus status, AuthorSummary author,
		List<TagSummary> tags, List<ImageInfo> images, int commentCount, int revisionCount, boolean edited,
		boolean bookmarked, Instant createdAt, Instant updatedAt) {
}
