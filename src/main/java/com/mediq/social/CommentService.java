package com.mediq.social;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.Cursor;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.ImageInfo;
import com.mediq.content.CommentMedia;
import com.mediq.content.ContentRootService;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.content.InlineImageSanitizer;
import com.mediq.social.CommentRepository.Placement;
import com.mediq.social.CommentRepository.ReplyCount;
import com.mediq.social.dto.CommentResponse;
import com.mediq.social.dto.VoteResponse;
import com.mediq.social.entity.Comment;
import com.mediq.social.entity.Vote.State;
import com.mediq.social.entity.Vote.TargetType;
import com.mediq.user.AuthorLookup;
import jakarta.persistence.EntityManager;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CommentService {

	private final CommentRepository comments;
	private final CommentRevisionRepository revisions;
	private final ContentRootService roots;
	private final SocialActorAccess actors;
	private final CommentMedia media;
	private final InlineImageSanitizer sanitizer;
	private final CommentEvents events;
	private final AuthorLookup authorLookup;
	private final VoteStatisticsService votes;
	private final EntityManager entities;
	private final Clock clock;

	public CommentService(CommentRepository comments, CommentRevisionRepository revisions, ContentRootService roots,
			SocialActorAccess actors, CommentMedia media, InlineImageSanitizer sanitizer, CommentEvents events,
			AuthorLookup authorLookup, VoteStatisticsService votes, EntityManager entities, Clock clock) {
		this.comments = comments;
		this.revisions = revisions;
		this.roots = roots;
		this.actors = actors;
		this.media = media;
		this.sanitizer = sanitizer;
		this.events = events;
		this.authorLookup = authorLookup;
		this.votes = votes;
		this.entities = entities;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public CursorPaginationResponse<CommentResponse> listRootComments(RootType rootType, UUID rootId, UUID viewer,
			CursorQuery query) {
		roots.requireActive(rootType, rootId);
		Comment.RootType type = Comment.RootType.valueOf(rootType.name());
		Limit limit = Limit.of(query.fetchSize());
		List<Comment> rows = query.after()
			.map(cursor -> comments.findRootCommentsAfter(type, rootId, cursor.createdAt(), cursor.id(), limit))
			.orElseGet(() -> comments.findRootComments(type, rootId, limit));
		return page(rows, viewer, query);
	}

	@Transactional(readOnly = true)
	public CursorPaginationResponse<CommentResponse> listReplies(UUID commentId, UUID viewer, CursorQuery query) {
		Placement parent = activePlacement(commentId);
		roots.requireActive(rootType(parent.getRootType()), parent.getRootId());
		Limit limit = Limit.of(query.fetchSize());
		List<Comment> rows = query.after()
			.map(cursor -> comments.findRepliesByParentCommentIdAfter(commentId, cursor.createdAt(), cursor.id(), limit))
			.orElseGet(() -> comments.findRepliesByParentCommentId(commentId, limit));
		return page(rows, viewer, query);
	}

	@Transactional
	public CommentResponse create(UUID actorId, RootType type, UUID rootId, String content, List<UUID> imageIds) {
		UUID recipient = roots.requireActive(type, rootId).authorId();
		actors.lockMemberAndRecipient(actorId, recipient);
		roots.lockActive(type, rootId);
		return createComment(actorId, recipient, type, rootId, null, content, imageIds);
	}

	@Transactional
	public CommentResponse reply(UUID actorId, UUID commentId, String content, List<UUID> imageIds) {
		Placement placement = activePlacement(commentId);
		actors.lockMemberAndRecipient(actorId, placement.getAuthorId());
		Comment parent = lockActiveComment(commentId, placement);
		return createComment(actorId, parent.getAuthorId(), rootType(parent.getRootType()), parent.getRootId(),
				commentId, content, imageIds);
	}

	@Transactional
	public CommentResponse edit(UUID actorId, UUID commentId, String content, List<UUID> imageIds) {
		actors.lockMember(actorId);
		Comment comment = lockActiveComment(commentId);
		requireOwner(actorId, comment);
		List<ImageInfo> images = media.edit(actorId, commentId, imageIds);
		comments.updateContent(commentId, sanitizedContent(content, images));
		entities.refresh(comment);
		appendRevision(comment, actorId, images);
		List<UUID> ids = List.of(commentId);
		VoteResponse tally = votes.summarize(TargetType.COMMENT, ids, actorId).get(commentId);
		long replyCount = replyCounts(ids).getOrDefault(commentId, 0L);
		return response(comment, author(actorId), images, tally, replyCount);
	}

	@Transactional
	public void delete(UUID actorId, UUID commentId) {
		actors.lockMember(actorId);
		Comment comment = lockActiveComment(commentId);
		requireOwner(actorId, comment);
		comment.softDelete(Comment.DeleteReason.USER_DELETED, clock.instant());
		comments.flush();
		events.deleted(commentId, actorId);
	}

	/** Used by comment writes and votes after locking the acting account. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Comment lockActiveComment(UUID commentId) {
		return lockActiveComment(commentId, activePlacement(commentId));
	}

	private Comment lockActiveComment(UUID commentId, Placement placement) {
		roots.lockActive(rootType(placement.getRootType()), placement.getRootId());
		return comments.lockActiveById(commentId).orElseThrow(AppException::notFound);
	}

	private Placement activePlacement(UUID commentId) {
		return comments.findActivePlacement(commentId).orElseThrow(AppException::notFound);
	}

	private CommentResponse createComment(UUID actorId, UUID recipientId, RootType type, UUID rootId, UUID parentId,
			String content, List<UUID> imageIds) {
		List<ImageInfo> images = media.pending(actorId, imageIds);
		String cleanContent = sanitizedContent(content, images);
		Comment comment = comments.saveAndFlush(switch (type) {
			case QUESTION -> Comment.onQuestion(actorId, rootId, parentId, cleanContent);
			case ARTICLE -> Comment.onArticle(actorId, rootId, parentId, cleanContent);
		});
		media.attach(actorId, comment.getId(), imageIds);
		appendRevision(comment, actorId, images);
		events.created(comment.getId(), actorId, recipientId, type, rootId, parentId);
		return response(comment, author(actorId), images, new VoteResponse(0, 0, 0, State.NONE), 0);
	}

	private AuthorSummary author(UUID actorId) {
		return authorLookup.findAuthors(List.of(actorId)).get(actorId);
	}

	private void appendRevision(Comment comment, UUID actorId, List<ImageInfo> images) {
		revisions.append(comment.getId(), actorId, comment.getContent(), images.stream().map(ImageInfo::imageId).toList());
	}

	private String sanitizedContent(String content, List<ImageInfo> images) {
		String clean = sanitizer.sanitize(content, images).strip();
		if (clean.isBlank()) {
			throw AppException.validation("content", FieldErrorCode.BLANK);
		}
		if (clean.length() > 2000) {
			throw AppException.validation("content", FieldErrorCode.MAX_LENGTH_EXCEEDED);
		}
		return clean;
	}

	private CursorPaginationResponse<CommentResponse> page(List<Comment> rows, UUID viewer, CursorQuery query) {
		List<Comment> visible = rows.stream().limit(query.size()).toList();
		List<UUID> ids = visible.stream().map(Comment::getId).toList();
		List<UUID> authors = visible.stream().map(Comment::getAuthorId).distinct().toList();
		Map<UUID, AuthorSummary> summaries = authorLookup.findAuthors(authors);
		Map<UUID, List<ImageInfo>> images = media.list(ids);
		Map<UUID, VoteResponse> tallies = votes.summarize(TargetType.COMMENT, ids, viewer);
		Map<UUID, Long> counts = replyCounts(ids);
		return CursorPaginationResponse.of(rows, query, comment -> {
			UUID id = comment.getId();
			return response(comment, summaries.get(comment.getAuthorId()), images.getOrDefault(id, List.of()),
					tallies.get(id), counts.getOrDefault(id, 0L));
		}, comment -> new Cursor(comment.getCreatedAt(), comment.getId()));
	}

	private Map<UUID, Long> replyCounts(List<UUID> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return comments.countActiveReplies(ids).stream()
			.collect(Collectors.toMap(ReplyCount::getCommentId, ReplyCount::getReplyCount));
	}

	private static void requireOwner(UUID actorId, Comment comment) {
		if (!comment.getAuthorId().equals(actorId)) {
			throw AppException.notOwner();
		}
	}

	private static RootType rootType(Comment.RootType type) {
		return RootType.valueOf(type.name());
	}

	private static CommentResponse response(Comment comment, AuthorSummary author, List<ImageInfo> images,
			VoteResponse votes, long replyCount) {
		return new CommentResponse(comment.getId(), rootType(comment.getRootType()), comment.getRootId(),
				comment.getParentCommentId(), comment.getContent(), author, images, votes.upvoteCount(),
				votes.downvoteCount(), votes.score(), votes.myVote(), replyCount, comment.getUpdatedAt() != null,
				comment.getCreatedAt(), comment.getUpdatedAt());
	}

}
