package com.mediq.content;

import java.util.Optional;
import java.util.UUID;

import com.mediq.content.entity.Tag;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TagRepository extends JpaRepository<Tag, UUID> {

	Page<Tag> findByDeletedAtIsNull(Pageable pageable);

	/**
	 * Active tags whose name contains {@code q}, ignoring case and diacritics (API-SOC-11). {@code q} must have its LIKE
	 * wildcards escaped with {@code !}.
	 */
	@Query("""
			select t from Tag t
			where t.deletedAt is null
			  and cast(function('fn_unaccent_immutable', lower(t.name)) as String)
			      like concat('%', cast(function('fn_unaccent_immutable', lower(:q)) as String), '%') escape '!'
			""")
	Page<Tag> searchActive(@Param("q") String q, Pageable pageable);

	/**
	 * Active tags for {@code GET /search}: the name contains {@code likeText} (LIKE wildcards escaped by {@code !}),
	 * ignoring case and diacritics, or resembles {@code q} through the trigram index (a typo). Best match first.
	 */
	@Query(value = """
			select t.id as id,
			       cast(case when fn_unaccent_immutable(lower(t.name)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!' then 0.1 else 0.0 end
			            + 0.2 * similarity(fn_unaccent_immutable(lower(t.name)), fn_unaccent_immutable(lower(:q)))
			            as double precision) as relevance
			from tags t
			where t.deleted_at is null
			  and (fn_unaccent_immutable(lower(t.name)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'
			       or fn_unaccent_immutable(lower(t.name)) % fn_unaccent_immutable(lower(:q)))
			order by relevance desc, t.name asc, t.id asc
			""",
			countQuery = """
			select count(*)
			from tags t
			where t.deleted_at is null
			  and (fn_unaccent_immutable(lower(t.name)) like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'
			       or fn_unaccent_immutable(lower(t.name)) % fn_unaccent_immutable(lower(:q)))
			""",
			nativeQuery = true)
	Page<SearchRow> searchRanked(@Param("q") String q, @Param("likeText") String likeText, Pageable pageable);

	/** Checks whether an active (non-deleted) tag already exists with the same name, case-insensitively. */
	boolean existsByNameIgnoreCaseAndDeletedAtIsNull(String name);

	/** Loads an active (non-deleted) tag by UUID. */
	Optional<Tag> findByIdAndDeletedAtIsNull(UUID id);

}
