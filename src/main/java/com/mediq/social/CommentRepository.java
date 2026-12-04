package com.mediq.social;

import java.util.List;
import java.util.UUID;

import com.mediq.social.entity.Comment;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CommentRepository extends JpaRepository<Comment, UUID> {

	@Query("""
			select c
			from Comment c
			where c.rootType = ARTICLE
			  and c.rootId = :articleId
			  and c.parentCommentId is null
			  and c.deletedAt is null
			order by c.createdAt desc, c.id desc
			""")
	List<Comment> findRootCommentsByArticleId(@Param("articleId") UUID articleId, Limit limit);

	@Query("""
			select c
			from Comment c
			where c.parentCommentId = :parentCommentId
			  and c.deletedAt is null
			order by c.createdAt desc, c.id desc
			""")
	List<Comment> findRepliesByParentCommentId(@Param("parentCommentId") UUID parentCommentId, Limit limit);
}
