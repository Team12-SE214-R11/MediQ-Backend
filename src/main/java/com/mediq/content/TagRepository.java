package com.mediq.content;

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

}
