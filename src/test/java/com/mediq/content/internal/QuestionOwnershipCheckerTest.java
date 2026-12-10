package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.mediq.content.QuestionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class QuestionOwnershipCheckerTest {

	private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a8b-9c0d-1e2f3a4b5c6d");
	private static final UUID AUTHOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@Mock
	private QuestionRepository questions;

	@InjectMocks
	private QuestionOwnershipChecker checker;

	@Test
	void supportsOnlyItsOwnTypeIgnoringCase() {
		assertThat(checker.supports("QUESTION")).isTrue();
		assertThat(checker.supports("question")).isTrue();
		assertThat(checker.supports("COMMENT")).isFalse();
		assertThat(checker.supports(null)).isFalse();
	}

	@Test
	void returnsTheAuthorOfAnActiveQuestion() {
		when(questions.findActiveAuthorId(ID)).thenReturn(Optional.of(AUTHOR));

		assertThat(checker.findOwnerId(ID)).contains(AUTHOR);
	}

	@Test
	void isEmptyForAMissingOrSoftDeletedQuestion() {
		when(questions.findActiveAuthorId(ID)).thenReturn(Optional.empty());

		assertThat(checker.findOwnerId(ID)).isEmpty();
	}

}
