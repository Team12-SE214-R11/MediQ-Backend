package com.mediq.social;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.social.entity.Comment;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CommentRepository extends JpaRepository<Comment, UUID> {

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
}
