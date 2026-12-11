package com.mediq.content.entity;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public record ArticleTagId(@Column(name = "article_id", nullable = false) UUID articleId,
		@Column(name = "tag_id", nullable = false) UUID tagId) implements Serializable {
}
