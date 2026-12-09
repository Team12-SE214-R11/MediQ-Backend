package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.QuestionRepository;
import com.mediq.content.QuestionTagRepository;
import com.mediq.content.RevisionRepository;
import com.mediq.content.dto.SaveQuestionRequest;
import com.mediq.content.entity.ContentStatus;
import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Question;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class QuestionServiceImplTest {

	private static final UUID AUTHOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID STRANGER = UUID.fromString("0f9a3a7e-4b1d-4a63-9d3c-0d9a3a7e4b1d");
	private static final UUID QUESTION_ID = UUID.fromString("a1b2c3d4-e5f6-4a8b-9c0d-1e2f3a4b5c6d");
	private static final SaveQuestionRequest REQUEST = new SaveQuestionRequest("Đau bụng", "Nội dung",
			List.of(UUID.randomUUID()), null);

	@Mock
	private QuestionRepository questions;
	@Mock
	private QuestionTagRepository questionTags;
	@Mock
	private RevisionRepository revisions;
	@Mock
	private ContentTagSupport tagSupport;
	@Mock
	private ContentImageSupport imageSupport;
	@Mock
	private ContentAssembler assembler;
	@Mock
	private ApplicationEventPublisher events;

	private QuestionServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new QuestionServiceImpl(questions, questionTags, revisions, tagSupport, imageSupport, assembler,
				events);
	}

	@Test
	void aStrangerCannotEditAQuestion() {
		when(questions.lockActiveById(QUESTION_ID)).thenReturn(Optional.of(new Question(AUTHOR, "t", "b")));

		assertThatThrownBy(() -> service.edit(STRANGER, QUESTION_ID, REQUEST)).isInstanceOfSatisfying(
				AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_OWNER));
		verify(revisions, never()).save(any());
		verify(questions, never()).saveText(any(), any(), any());
	}

	@Test
	void aStrangerCannotDeleteAQuestion() {
		when(questions.lockActiveById(QUESTION_ID)).thenReturn(Optional.of(new Question(AUTHOR, "t", "b")));

		assertThatThrownBy(() -> service.delete(STRANGER, QUESTION_ID)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_OWNER));
		verify(events, never()).publishEvent(any(Object.class));
	}

	@Test
	void aDeletedOrMissingQuestionIsNotFound() {
		when(questions.lockActiveById(QUESTION_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.delete(AUTHOR, QUESTION_ID)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void theAuthorDeletesSoftlyWithUserDeletedAndTheEventIsPublished() {
		Question question = new Question(AUTHOR, "t", "b");
		when(questions.lockActiveById(QUESTION_ID)).thenReturn(Optional.of(question));

		service.delete(AUTHOR, QUESTION_ID);

		assertThat(question.getStatus()).isEqualTo(ContentStatus.DELETED);
		assertThat(question.getDeleteReason()).isEqualTo(DeleteReason.USER_DELETED);
		ArgumentCaptor<ContentDeletedEvent> event = ArgumentCaptor.forClass(ContentDeletedEvent.class);
		verify(events).publishEvent(event.capture());
		assertThat(event.getValue().contentId()).isEqualTo(QUESTION_ID);
	}

	@Test
	void aDuplicateTagIdIsRejectedBeforeAnythingIsWritten() {
		SaveQuestionRequest duplicate = new SaveQuestionRequest("t", "b",
				List.of(UUID.fromString("b8f72922-38e5-4a62-a567-93e506929c41"),
						UUID.fromString("b8f72922-38e5-4a62-a567-93e506929c41")),
				null);

		assertThatThrownBy(() -> service.create(AUTHOR, duplicate)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED));
		verify(questions, never()).saveAndFlush(any());
	}

}
