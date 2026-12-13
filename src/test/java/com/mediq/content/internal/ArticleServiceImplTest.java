package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ArticleTagRepository;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.RevisionRepository;
import com.mediq.content.dto.SaveArticleRequest;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.ContentStatus;
import com.mediq.content.entity.DeleteReason;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class ArticleServiceImplTest {

	private static final UUID DOCTOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID ARTICLE_ID = UUID.fromString("f1e2d3c4-b5a6-4980-8a2b-3c4d5e6f7a8b");
	private static final SaveArticleRequest REQUEST = new SaveArticleRequest("Tăng huyết áp", "Nội dung",
			List.of(UUID.randomUUID()), List.of());

	@Mock
	private ArticleRepository articles;
	@Mock
	private ArticleTagRepository articleTags;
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
	@Mock
	private UserAccountService userAccounts;

	private ArticleServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new ArticleServiceImpl(articles, articleTags, revisions, tagSupport, imageSupport, assembler,
				events, userAccounts);
	}

	private void accountIs(UUID id, Role role, AccountStatus status) {
		when(userAccounts.findActiveOrSuspendedById(id)).thenReturn(Optional
			.of(new AccountAuthView(id, "a@example.test", "user", "User", role, status, true, null, null)));
	}

	@Test
	void listingByAuthorUsesTheAuthorQueriesAndNarrowsByTag() {
		UUID tag = UUID.randomUUID();
		when(articles.findFeedByAuthor(eq(DOCTOR), any())).thenReturn(List.of());
		when(articles.findFeedByAuthorAndTag(eq(DOCTOR), eq(tag), any())).thenReturn(List.of());

		service.listByAuthor(DOCTOR, DOCTOR, null, new CursorQuery(null, null));
		service.listByAuthor(DOCTOR, DOCTOR, tag, new CursorQuery(null, null));

		verify(articles).findFeedByAuthor(eq(DOCTOR), any());
		verify(articles).findFeedByAuthorAndTag(eq(DOCTOR), eq(tag), any());
		verify(articles, never()).findFeed(any());
	}

	@Test
	void aNormalUserCannotPublishEvenWithAValidToken() {
		accountIs(DOCTOR, Role.NORMAL_USER, AccountStatus.ACTIVE);

		assertThatThrownBy(() -> service.create(DOCTOR, REQUEST)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
		verifyNoInteractions(articles, revisions);
	}

	@Test
	void aSuspendedDoctorCannotPublish() {
		accountIs(DOCTOR, Role.VERIFIED_DOCTOR, AccountStatus.SUSPENDED);

		assertThatThrownBy(() -> service.create(DOCTOR, REQUEST)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
	}

	@Test
	void editingAMissingArticleIsNotFound() {
		accountIs(DOCTOR, Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		when(articles.lockActiveById(ARTICLE_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.edit(DOCTOR, ARTICLE_ID, REQUEST)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void deletingOwnArticleSoftDeletesItAndPublishesTheEvent() {
		accountIs(DOCTOR, Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		Article article = new Article(DOCTOR, "t", "b");
		when(articles.lockActiveById(ARTICLE_ID)).thenReturn(Optional.of(article));

		service.delete(DOCTOR, ARTICLE_ID);

		assertThat(article.getStatus()).isEqualTo(ContentStatus.DELETED);
		assertThat(article.getDeleteReason()).isEqualTo(DeleteReason.USER_DELETED);
		assertThat(article.getDeletedAt()).isNotNull();
		ArgumentCaptor<ContentDeletedEvent> event = ArgumentCaptor.forClass(ContentDeletedEvent.class);
		verify(events).publishEvent(event.capture());
		assertThat(event.getValue().contentId()).isEqualTo(ARTICLE_ID);
		assertThat(event.getValue().actorId()).isEqualTo(DOCTOR);
	}

}
