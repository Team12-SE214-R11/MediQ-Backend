package com.mediq.social;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Public service contract of the {@code social} module consumed by {@code moderation} for inspecting reported comments
 * and executing admin cascade removals.
 */
public interface CommentModerationService {

	/** Loads a comment (including soft-deleted rows) for report target inspection. */
	Optional<CommentView> findComment(UUID commentId);

	/** Batch-loads comments keyed by UUID for report queue excerpts and filtering. */
	Map<UUID, CommentView> findComments(Collection<UUID> commentIds);

	/**
	 * Soft-deletes an {@code ACTIVE} comment with {@code ADMIN_REMOVED}, triggering PostgreSQL recursive cascade
	 * deletion of descendant replies and attached images. Throws 404 {@code NOT_FOUND} if absent or already deleted.
	 */
	Instant removeCommentByAdmin(UUID commentId);

	/** Lists child comments cascaded by a root deletion at {@code deletedAt}. */
	List<CascadedCommentView> findCascadedByRootRemoval(CommentRootType rootType, UUID rootId, Instant deletedAt);

	/** Lists descendant replies cascaded by a parent comment deletion at {@code deletedAt}. */
	List<CascadedCommentView> findCascadedByParentRemoval(CommentRootType rootType, UUID rootId, Instant deletedAt);

	/** Minimal projection of a cascaded comment for closing open moderation reports. */
	record CascadedCommentView(UUID id, UUID authorId) {
	}

	/** Root content type of a comment without exposing {@code social} entities. */
	enum CommentRootType {
		QUESTION,
		ARTICLE
	}

	/** Projection of a comment without exposing JPA entities across module boundaries. */
	record CommentView(UUID id, boolean active, CommentRootType rootType, UUID rootId, String content,
			UUID authorId) {
	}

}
