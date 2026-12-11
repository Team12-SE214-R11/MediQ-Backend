package com.mediq.content.dto;

import java.time.Instant;
import java.util.UUID;

/** One entry of {@code GET /tags}: {@code contentCount} is the number of active questions and articles with the tag. */
public record TagItem(UUID id, String name, long contentCount, Instant createdAt) {
}
