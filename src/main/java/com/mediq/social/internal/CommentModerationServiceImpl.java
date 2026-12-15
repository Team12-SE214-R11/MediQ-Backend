package com.mediq.social.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.social.CommentModerationService;
import com.mediq.social.CommentRepository;
import com.mediq.social.entity.Comment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link CommentModerationService} backing comment report projections and admin cascade
 * deletion.
 */
@Service
public class CommentModerationServiceImpl implements CommentModerationService {

	private final CommentRepository commentRepository;
	private final Clock clock;

	/** Creates the service backed by {@link CommentRepository} and a UTC {@link Clock}. */
	public CommentModerationServiceImpl(CommentRepository commentRepository, Clock clock) {
		this.commentRepository = commentRepository;
		this.clock = clock;
	}

	/** Loads a comment (including {@code DELETED} rows) for report target rendering. */
	@Override
	@Transactional(readOnly = true)
	public Optional<CommentView> findComment(UUID commentId) {
		return commentRepository.findById(commentId).map(CommentModerationServiceImpl::toView);
	}

	/** Batch-loads comment projections keyed by UUID. */
	@Override
	@Transactional(readOnly = true)
	public Map<UUID, CommentView> findComments(Collection<UUID> commentIds) {
		if (commentIds == null || commentIds.isEmpty()) {
			return Map.of();
		}
		Map<UUID, CommentView> result = new LinkedHashMap<>();
		commentRepository.findAllById(commentIds).forEach(comment -> result.put(comment.getId(), toView(comment)));
		return result;
	}

	/**
	 * Marks an {@code ACTIVE} comment {@code DELETED} with {@code ADMIN_REMOVED} and flushes so
	 * {@code fn_cascade_comment_deletion} recursively cascades descendant replies and images.
	 */
	@Override
	@Transactional
	public Instant removeCommentByAdmin(UUID commentId) {
		Comment comment = commentRepository.findById(commentId)
			.filter(existing -> existing.getStatus() == Comment.Status.ACTIVE && existing.getDeletedAt() == null)
			.orElseThrow(AppException::notFound);
		Instant now = clock.instant();
		comment.softDelete(Comment.DeleteReason.ADMIN_REMOVED, now);
		commentRepository.saveAndFlush(comment);
		return comment.getDeletedAt();
	}

	/** Lists child comments soft-deleted by {@code CASCADE_FROM_ROOT} at {@code deletedAt}. */
	@Override
	@Transactional(readOnly = true)
	public List<CascadedCommentView> findCascadedByRootRemoval(CommentRootType rootType, UUID rootId,
			Instant deletedAt) {
		return findCascaded(rootType, rootId, deletedAt, Comment.DeleteReason.CASCADE_FROM_ROOT);
	}

	/** Lists descendant replies soft-deleted by {@code CASCADE_FROM_PARENT} at {@code deletedAt}. */
	@Override
	@Transactional(readOnly = true)
	public List<CascadedCommentView> findCascadedByParentRemoval(CommentRootType rootType, UUID rootId,
			Instant deletedAt) {
		return findCascaded(rootType, rootId, deletedAt, Comment.DeleteReason.CASCADE_FROM_PARENT);
	}

	private List<CascadedCommentView> findCascaded(CommentRootType rootType, UUID rootId, Instant deletedAt,
			Comment.DeleteReason reason) {
		return commentRepository
			.findCascadedComments(Comment.RootType.valueOf(rootType.name()), rootId, deletedAt, reason)
			.stream()
			.map(row -> new CascadedCommentView(row.getId(), row.getAuthorId()))
			.toList();
	}

	private static CommentView toView(Comment comment) {
		boolean active = comment.getStatus() == Comment.Status.ACTIVE && comment.getDeletedAt() == null;
		CommentRootType rootType = CommentRootType.valueOf(comment.getRootType().name());
		return new CommentView(comment.getId(), active, rootType, comment.getRootId(), comment.getContent(),
				comment.getAuthorId());
	}

}
