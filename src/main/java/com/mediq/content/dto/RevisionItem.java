package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.ImageInfo;
import com.mediq.content.entity.Revision;

/** One snapshot in {@code GET /revisions} (API-SOC-17). {@code titleSnapshot} is null for a comment. */
public record RevisionItem(UUID id, int revisionNumber, Revision.ContentType targetType, UUID targetId,
		String titleSnapshot, String bodySnapshot, List<ImageInfo> images, AuthorSummary editedBy,
		Instant createdAt) {
}
