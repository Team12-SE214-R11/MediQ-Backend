package com.mediq.content.internal;

import java.util.UUID;

import com.mediq.content.ArticleRepository;
import com.mediq.content.AuthorArticleCountLookup;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class AuthorArticleCountLookupImpl implements AuthorArticleCountLookup {

	private final ArticleRepository articles;

	AuthorArticleCountLookupImpl(ArticleRepository articles) {
		this.articles = articles;
	}

	@Override
	@Transactional(readOnly = true)
	public long countActiveArticles(UUID authorId) {
		return articles.countByAuthorIdAndDeletedAtIsNull(authorId);
	}

}
