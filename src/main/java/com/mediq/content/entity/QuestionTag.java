package com.mediq.content.entity;

import java.util.UUID;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Link row {@code question_tags}. A row is never updated: tags are added or removed. */
@Entity
@Table(name = "question_tags")
public class QuestionTag {

	@EmbeddedId
	private QuestionTagId id;

	protected QuestionTag() {
	}

	public QuestionTag(UUID questionId, UUID tagId) {
		this.id = new QuestionTagId(questionId, tagId);
	}

	public QuestionTagId getId() {
		return id;
	}

}
