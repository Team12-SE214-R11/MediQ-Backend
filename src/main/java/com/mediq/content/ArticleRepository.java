package com.mediq.content;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.content.entity.Article;
import com.mediq.content.entity.ContentStatus;
import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ArticleRepository extends JpaRepository<Article, UUID> {

	Optional<Article> findByIdAndDeletedAtIsNull(UUID id);

	/** Articles of one author that are not deleted (API-DV-11 {@code activeArticleCount}). */
	long countByAuthorIdAndDeletedAtIsNull(UUID authorId);

	/** Author of an active {@code Article}; empty when it does not exist or is soft-deleted (used by the ownership checker). */
	@Query("select q.authorId from Article q where q.id = :id and q.deletedAt is null")
	Optional<UUID> findActiveAuthorId(@Param("id") UUID id);

	/** Serialises concurrent edits of one article, so revision numbers stay gapless. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select q from Article q where q.id = :id and q.deletedAt is null")
	Optional<Article> lockActiveById(@Param("id") UUID id);

	@Query("""
			select q from Article q
			where q.deletedAt is null
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeed(Limit limit);

	@Query("""
			select q from Article q
			where q.deletedAt is null
			  and (q.createdAt, q.id) < (:createdAt, :id)
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeedAfter(@Param("createdAt") Instant createdAt, @Param("id") UUID id, Limit limit);

	@Query("""
			select q from Article q
			where q.deletedAt is null
			  and exists (select 1 from ArticleTag qt where qt.id.articleId = q.id and qt.id.tagId = :tagId)
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeedByTag(@Param("tagId") UUID tagId, Limit limit);

	@Query("""
			select q from Article q
			where q.deletedAt is null
			  and exists (select 1 from ArticleTag qt where qt.id.articleId = q.id and qt.id.tagId = :tagId)
			  and (q.createdAt, q.id) < (:createdAt, :id)
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeedByTagAfter(@Param("tagId") UUID tagId, @Param("createdAt") Instant createdAt,
			@Param("id") UUID id, Limit limit);

	@Query("""
			select q from Article q
			where q.deletedAt is null and q.authorId = :authorId
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeedByAuthor(@Param("authorId") UUID authorId, Limit limit);

	@Query("""
			select q from Article q
			where q.deletedAt is null and q.authorId = :authorId
			  and (q.createdAt, q.id) < (:createdAt, :id)
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeedByAuthorAfter(@Param("authorId") UUID authorId, @Param("createdAt") Instant createdAt,
			@Param("id") UUID id, Limit limit);

	@Query("""
			select q from Article q
			where q.deletedAt is null and q.authorId = :authorId
			  and exists (select 1 from ArticleTag qt where qt.id.articleId = q.id and qt.id.tagId = :tagId)
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeedByAuthorAndTag(@Param("authorId") UUID authorId, @Param("tagId") UUID tagId, Limit limit);

	@Query("""
			select q from Article q
			where q.deletedAt is null and q.authorId = :authorId
			  and exists (select 1 from ArticleTag qt where qt.id.articleId = q.id and qt.id.tagId = :tagId)
			  and (q.createdAt, q.id) < (:createdAt, :id)
			order by q.createdAt desc, q.id desc
			""")
	List<Article> findFeedByAuthorAndTagAfter(@Param("authorId") UUID authorId, @Param("tagId") UUID tagId,
			@Param("createdAt") Instant createdAt, @Param("id") UUID id, Limit limit);

	/**
	 * Writes the text columns even when the values did not change, so the {@code updated_at} trigger fires for every
	 * saved edit (the trigger watches the columns in the SET list). Native on purpose: the entity maps both columns as
	 * not updatable. The persistence context is cleared; reload the row afterwards.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = "update articles set title = :title, body = :body where id = :id and deleted_at is null",
			nativeQuery = true)
	int saveText(@Param("id") UUID id, @Param("title") String title, @Param("body") String body);

	/**
	 * Vietnamese full-text search without diacritics (REQ-SOC-018) over titles, bodies, tag names and author names: the generated
	 * {@code search_vector} and the query both pass through {@code fn_unaccent_immutable}, and the title, tag names
	 * and author names match partially through the trigram indexes. A hit that only matches a tag or an author still
	 * ranks above zero. Each way of matching is its own
	 * {@code UNION} branch, so that it can use its own index; one {@code OR} over all of them reads every row.
	 * {@code likeText} is {@code q} with LIKE wildcards escaped by {@code !}. A title that only resembles {@code q}
	 * (a typo) matches through {@code pg_trgm} word similarity ({@code <%}, GIN trigram index) and adds a small bonus.
	 */
	@Query(value = """
			select q.id as id,
			       cast(ts_rank(q.search_vector, websearch_to_tsquery('simple', fn_unaccent_immutable(:q)))
			            + case when fn_unaccent_immutable(lower(q.title)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!' then 0.1 else 0.05 end
			            + 0.2 * word_similarity(fn_unaccent_immutable(lower(:q)), fn_unaccent_immutable(lower(q.title)))
			            as double precision) as relevance
			from articles q
			where q.deleted_at is null
			  and q.id in (
    select id from articles where search_vector @@ websearch_to_tsquery('simple', fn_unaccent_immutable(:q))
    union
    select id from articles where fn_unaccent_immutable(lower(title)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'
    union
    select id from articles where fn_unaccent_immutable(lower(:q)) <% fn_unaccent_immutable(lower(title))
    union
    select ct.article_id from article_tags ct join tags t on t.id = ct.tag_id where t.deleted_at is null and fn_unaccent_immutable(lower(t.name)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'
    union
    select a.id from accounts ac join articles a on a.author_id = ac.id where ac.deleted_at is null and (fn_unaccent_immutable(lower(ac.display_name)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!' or fn_unaccent_immutable(lower(ac.username)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'))
order by relevance desc, q.created_at desc, q.id desc
			""",
			countQuery = """
			select count(*)
			from articles q
			where q.deleted_at is null
			  and q.id in (
    select id from articles where search_vector @@ websearch_to_tsquery('simple', fn_unaccent_immutable(:q))
    union
    select id from articles where fn_unaccent_immutable(lower(title)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'
    union
    select id from articles where fn_unaccent_immutable(lower(:q)) <% fn_unaccent_immutable(lower(title))
    union
    select ct.article_id from article_tags ct join tags t on t.id = ct.tag_id where t.deleted_at is null and fn_unaccent_immutable(lower(t.name)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'
    union
    select a.id from accounts ac join articles a on a.author_id = ac.id where ac.deleted_at is null and (fn_unaccent_immutable(lower(ac.display_name)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!' or fn_unaccent_immutable(lower(ac.username)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'))
""",
			nativeQuery = true)
	Page<SearchRow> search(@Param("q") String q, @Param("likeText") String likeText, Pageable pageable);

	/** Counts active articles for the admin dashboard (API-ADM-16). */
	long countByStatusAndDeletedAtIsNull(ContentStatus status);

}
