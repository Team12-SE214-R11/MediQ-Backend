package com.mediq.social.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mediq.content.ContentRootService.RootType;

public record BookmarkState(RootType targetType, UUID targetId, boolean bookmarked,
		@JsonInclude(JsonInclude.Include.ALWAYS) Instant bookmarkedAt) {
}
