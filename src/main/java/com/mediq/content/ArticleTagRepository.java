package com.mediq.content;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.mediq.content.entity.ArticleTag;
import com.mediq.content.entity.ArticleTagId;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ArticleTagRepository extends JpaRepository<ArticleTag, ArticleTagId> {

	/** Tags of many articles in one query, each article's tags by name. */
	@Query("""
			select new com.mediq.content.TagRow(qt.id.articleId, t.id, t.name)
			from ArticleTag qt, Tag t
			where t.id = qt.id.tagId and qt.id.articleId in :ids
			order by t.name asc, t.id asc
			""")
	List<TagRow> findTagRows(@Param("ids") Collection<UUID> ids);

	@Query("select qt.id.tagId from ArticleTag qt where qt.id.articleId = :articleId")
	List<UUID> findTagIds(@Param("articleId") UUID articleId);

	@Modifying(flushAutomatically = true)
	@Query("delete from ArticleTag qt where qt.id.articleId = :articleId and qt.id.tagId in :tagIds")
	int deleteTags(@Param("articleId") UUID articleId, @Param("tagIds") Collection<UUID> tagIds);

	/** Active articles per tag, for the tag list (BR-11: deleted articles do not count). */
	@Query("""
			select new com.mediq.content.TagCount(qt.id.tagId, count(qt))
			from ArticleTag qt, Article q
			where q.id = qt.id.articleId and q.deletedAt is null and qt.id.tagId in :tagIds
			group by qt.id.tagId
			""")
	List<TagCount> countActiveByTag(@Param("tagIds") Collection<UUID> tagIds);

}
