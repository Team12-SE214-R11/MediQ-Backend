package com.mediq.content.entity;

import java.util.UUID;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Link row {@code article_tags}. A row is never updated: tags are added or removed. */
@Entity
@Table(name = "article_tags")
public class ArticleTag {

	@EmbeddedId
	private ArticleTagId id;

	protected ArticleTag() {
	}

	public ArticleTag(UUID articleId, UUID tagId) {
		this.id = new ArticleTagId(articleId, tagId);
	}

	public ArticleTagId getId() {
		return id;
	}

}
