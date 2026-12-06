package com.mediq.content;

import java.util.Optional;
import java.util.UUID;

import com.mediq.content.entity.Article;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for {@link Article} persistence and moderation lookups.
 */
public interface ArticleRepository extends JpaRepository<Article, UUID> {

	/** Loads an active (non-deleted) article by UUID. */
	Optional<Article> findByIdAndDeletedAtIsNull(UUID id);

	/** Counts active articles for the admin dashboard (API-ADM-16). */
	long countByStatusAndDeletedAtIsNull(Article.Status status);

}
