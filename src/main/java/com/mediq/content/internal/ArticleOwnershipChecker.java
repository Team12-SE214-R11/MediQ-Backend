package com.mediq.content.internal;

import java.util.Optional;
import java.util.UUID;

import com.mediq.content.ArticleRepository;
import com.mediq.security.OwnershipChecker;

import org.springframework.stereotype.Component;

/**
 * Resolves the author of a {@code ARTICLE} for {@code hasPermission(#id, 'ARTICLE', ...)}. Empty for a missing or
 * soft-deleted article, which the evaluator turns into 404 {@code NOT_FOUND}; another author gives 403 {@code NOT_OWNER}.
 */
@Component
class ArticleOwnershipChecker implements OwnershipChecker {

	static final String TARGET_TYPE = "ARTICLE";

	private final ArticleRepository articles;

	ArticleOwnershipChecker(ArticleRepository articles) {
		this.articles = articles;
	}

	@Override
	public boolean supports(String targetType) {
		return TARGET_TYPE.equalsIgnoreCase(targetType);
	}

	@Override
	public Optional<UUID> findOwnerId(UUID resourceId) {
		return articles.findActiveAuthorId(resourceId);
	}

}
