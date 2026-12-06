package com.mediq.content;

import java.util.Optional;
import java.util.UUID;

import com.mediq.content.entity.Question;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for {@link Question} persistence and moderation lookups.
 */
public interface QuestionRepository extends JpaRepository<Question, UUID> {

	/** Loads an active (non-deleted) question by UUID. */
	Optional<Question> findByIdAndDeletedAtIsNull(UUID id);

	/** Counts active questions for the admin dashboard (API-ADM-16). */
	long countByStatusAndDeletedAtIsNull(Question.Status status);

}
