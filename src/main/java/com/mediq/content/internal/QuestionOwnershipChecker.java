package com.mediq.content.internal;

import java.util.Optional;
import java.util.UUID;

import com.mediq.content.QuestionRepository;
import com.mediq.security.OwnershipChecker;

import org.springframework.stereotype.Component;

/**
 * Resolves the author of a {@code QUESTION} for {@code hasPermission(#id, 'QUESTION', ...)}. Empty for a missing or
 * soft-deleted question, which the evaluator turns into 404 {@code NOT_FOUND}; another author gives 403 {@code NOT_OWNER}.
 */
@Component
class QuestionOwnershipChecker implements OwnershipChecker {

	static final String TARGET_TYPE = "QUESTION";

	private final QuestionRepository questions;

	QuestionOwnershipChecker(QuestionRepository questions) {
		this.questions = questions;
	}

	@Override
	public boolean supports(String targetType) {
		return TARGET_TYPE.equalsIgnoreCase(targetType);
	}

	@Override
	public Optional<UUID> findOwnerId(UUID resourceId) {
		return questions.findActiveAuthorId(resourceId);
	}

}
