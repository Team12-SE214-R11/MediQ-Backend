package com.mediq.content.entity;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public record QuestionTagId(@Column(name = "question_id", nullable = false) UUID questionId,
		@Column(name = "tag_id", nullable = false) UUID tagId) implements Serializable {
}
