package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ImageRepository;
import com.mediq.content.QuestionRepository;
import com.mediq.content.RevisionRepository;
import com.mediq.content.RevisionTargetLookup;
import com.mediq.content.dto.RevisionItem;
import com.mediq.content.entity.Image;
import com.mediq.content.entity.Question;
import com.mediq.content.entity.Revision;
import com.mediq.user.AuthorLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class RevisionServiceImplTest {

	private static final UUID TARGET = UUID.fromString("a1b2c3d4-e5f6-4a8b-9c0d-1e2f3a4b5c6d");
	private static final UUID EDITOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@Mock
	private RevisionRepository revisions;
	@Mock
	private QuestionRepository questions;
	@Mock
	private ArticleRepository articles;
	@Mock
	private RevisionTargetLookup commentLookup;
	@Mock
	private ImageRepository images;
	@Mock
	private ContentImageSupport imageSupport;
	@Mock
	private AuthorLookup authorLookup;

	private RevisionServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new RevisionServiceImpl(revisions, questions, articles, commentLookup, images, imageSupport,
				authorLookup);
	}

	@Test
	void aDeletedOrMissingQuestionIsNotFoundAndNothingIsQueried() {
		when(questions.findByIdAndDeletedAtIsNull(TARGET)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.list(Revision.ContentType.QUESTION, TARGET, new PageQuery(1, 20)))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
		verify(revisions, never()).findByContentTypeAndContentId(any(), any(), any());
	}

	@Test
	void aDeletedCommentIsNotFound() {
		when(commentLookup.isActiveComment(TARGET)).thenReturn(false);

		assertThatThrownBy(() -> service.list(Revision.ContentType.COMMENT, TARGET, new PageQuery(1, 20)))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void revisionsKeepTheirDetachedImagesAndNameADeletedEditorNeutrally() {
		when(questions.findByIdAndDeletedAtIsNull(TARGET))
			.thenReturn(Optional.of(new Question(EDITOR, "Đau bụng", "Nội dung")));
		UUID kept = UUID.randomUUID();
		UUID gone = UUID.randomUUID();
		Revision revision = new Revision(EDITOR, Revision.ContentType.QUESTION, TARGET, 2, "Đau bụng", "Nội dung mới",
				List.of(kept, gone));
		when(revisions.findByContentTypeAndContentId(any(), any(), any(Pageable.class)))
			.thenAnswer(inv -> new PageImpl<>(List.of(revision), inv.getArgument(2), 1));
		when(authorLookup.findAuthors(any())).thenReturn(Map.of());
		Image image = mock(Image.class);
		when(image.getId()).thenReturn(kept);
		when(images.findAllByIdInAndStatusIn(any(), any())).thenReturn(List.of(image));
		ImageInfo info = new ImageInfo(kept, "o", "d", "t");
		when(imageSupport.toInfo(image)).thenReturn(info);

		PaginationResponse<RevisionItem> page = service.list(Revision.ContentType.QUESTION, TARGET,
				new PageQuery(1, 20));

		assertThat(page.items()).singleElement().satisfies(item -> {
			assertThat(item.images()).containsExactly(info);
			assertThat(item.editedBy()).isEqualTo(
					new AuthorSummary(null, "deleted_user", "Deleted MediQ user", null, false));
		});
	}

}
