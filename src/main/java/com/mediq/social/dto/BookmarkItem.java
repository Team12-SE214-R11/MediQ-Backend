package com.mediq.social.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.user.dto.AuthorSummary;

public record BookmarkItem(RootType targetType, UUID targetId, boolean contentAvailable, String title,
		@JsonInclude(JsonInclude.Include.ALWAYS) AuthorSummary author, Instant bookmarkedAt) {
}
