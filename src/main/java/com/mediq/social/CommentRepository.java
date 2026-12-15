package com.mediq.social;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.social.entity.Comment;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CommentRepository extends JpaRepository<Comment, UUID> {

	@Query("""
			select c.rootType as rootType, c.rootId as rootId, c.authorId as authorId
			from Comment c where c.id = :id and c.deletedAt is null
			""")
	Optional<Placement> findActivePlacement(@Param("id") UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from Comment c where c.id = :id and c.deletedAt is null")
	Optional<Comment> lockActiveById(@Param("id") UUID id);

	@Query("""
			select c.parentCommentId as commentId, count(c) as replyCount
			from Comment c where c.parentCommentId in :commentIds and c.deletedAt is null
			group by c.parentCommentId
			""")
	List<ReplyCount> countActiveReplies(@Param("commentIds") Collection<UUID> commentIds);

	/** Includes content in the update when only attachments change so PostgreSQL records updated_at. */
	@Modifying(flushAutomatically = true)
	@Query("update Comment c set c.content = :content where c.id = :id and c.deletedAt is null")
	void updateContent(@Param("id") UUID id, @Param("content") String content);

	default List<Comment> findRootCommentsByArticleId(UUID articleId, Limit limit) {
		return findRootComments(Comment.RootType.ARTICLE, articleId, limit);
	}

	default List<Comment> findRootCommentsByQuestionId(UUID questionId, Limit limit) {
		return findRootComments(Comment.RootType.QUESTION, questionId, limit);
	}

	@Query("""
			select c
			from Comment c
			where c.rootType = :rootType
			  and c.rootId = :rootId
			  and c.parentCommentId is null
			  and c.deletedAt is null
			order by c.createdAt asc, c.id asc
			""")
	List<Comment> findRootComments(@Param("rootType") Comment.RootType rootType, @Param("rootId") UUID rootId,
			Limit limit);

	@Query("""
			select c
			from Comment c
			where c.rootType = :rootType
			  and c.rootId = :rootId
			  and c.parentCommentId is null
			  and c.deletedAt is null
			  and (c.createdAt, c.id) > (:createdAt, :id)
			order by c.createdAt asc, c.id asc
			""")
	List<Comment> findRootCommentsAfter(@Param("rootType") Comment.RootType rootType, @Param("rootId") UUID rootId,
			@Param("createdAt") Instant createdAt, @Param("id") UUID id, Limit limit);

	@Query("""
			select c
			from Comment c
			where c.parentCommentId = :parentCommentId
			  and c.deletedAt is null
			order by c.createdAt asc, c.id asc
			""")
	List<Comment> findRepliesByParentCommentId(@Param("parentCommentId") UUID parentCommentId, Limit limit);

	@Query("""
			select c
			from Comment c
			where c.parentCommentId = :parentCommentId
			  and c.deletedAt is null
			  and (c.createdAt, c.id) > (:createdAt, :id)
			order by c.createdAt asc, c.id asc
			""")
	List<Comment> findRepliesByParentCommentIdAfter(@Param("parentCommentId") UUID parentCommentId,
			@Param("createdAt") Instant createdAt, @Param("id") UUID id, Limit limit);

	/** Applies a vote delta atomically. Refresh a managed comment before reading its new score. */
	@Modifying(flushAutomatically = true)
	@Query("update Comment c set c.score = c.score + :delta where c.id = :commentId and c.deletedAt is null")
	int incrementScore(@Param("commentId") UUID commentId, @Param("delta") int delta);

	/** Lists comments soft-deleted by a root/parent cascade at the exact removal timestamp. */
	@Query("""
			select c.id as id, c.authorId as authorId
			from Comment c
			where c.rootType = :rootType
			  and c.rootId = :rootId
			  and c.deletedAt = :deletedAt
			  and c.deleteReason = :reason
			""")
	List<CascadedComment> findCascadedComments(@Param("rootType") Comment.RootType rootType,
			@Param("rootId") UUID rootId, @Param("deletedAt") Instant deletedAt,
			@Param("reason") Comment.DeleteReason reason);

	interface CascadedComment {

		UUID getId();

		UUID getAuthorId();

	}

	interface Placement {

		Comment.RootType getRootType();

		UUID getRootId();

		UUID getAuthorId();

	}

	interface ReplyCount {

		UUID getCommentId();

		long getReplyCount();

	}

}
