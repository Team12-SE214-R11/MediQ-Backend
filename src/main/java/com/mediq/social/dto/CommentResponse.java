package com.mediq.social.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.ImageInfo;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.social.entity.Vote.State;

public record CommentResponse(UUID id, RootType rootType, UUID rootId, UUID parentCommentId, String content,
		AuthorSummary author, List<ImageInfo> images, long upvoteCount, long downvoteCount, long score, State myVote,
		long replyCount, boolean edited, Instant createdAt, Instant updatedAt) {
}
