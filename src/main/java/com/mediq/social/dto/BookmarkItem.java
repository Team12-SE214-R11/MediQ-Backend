package com.mediq.social.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mediq.common.api.AuthorSummary;
import com.mediq.content.ContentRootService.RootType;

public record BookmarkItem(RootType targetType, UUID targetId, boolean contentAvailable, String title,
		@JsonInclude(JsonInclude.Include.ALWAYS) AuthorSummary author, Instant bookmarkedAt) {
}
