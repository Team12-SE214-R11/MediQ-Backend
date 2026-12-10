package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.Cursor;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ArticleTagRepository;
import com.mediq.content.QuestionRepository;
import com.mediq.content.QuestionTagRepository;
import com.mediq.content.ContentEngagementLookup.Engagement;
import com.mediq.content.MyVote;
import com.mediq.content.TagContentFilter;
import com.mediq.content.TagRepository;
import com.mediq.content.dto.TagContentItem;
import com.mediq.content.dto.TagContentItem.ContentType;
import com.mediq.content.dto.TagContentsResponse;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.Question;
import com.mediq.content.entity.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class TagServiceImplTest {

	private static final UUID TAG_ID = UUID.fromString("b8f72922-38e5-4a62-a567-93e506929c41");
	private static final UUID AUTHOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID VIEWER = UUID.fromString("d44a2178-9d83-43c4-a9fd-57349013a442");
	private static final Instant T1 = Instant.parse("2026-12-08T01:00:00Z");
	private static final Instant T2 = Instant.parse("2026-12-08T02:00:00Z");
	private static final Instant T3 = Instant.parse("2026-12-08T03:00:00Z");

	@Mock
	private TagRepository tags;
	@Mock
	private QuestionTagRepository questionTags;
	@Mock
	private ArticleTagRepository articleTags;
	@Mock
	private QuestionRepository questions;
	@Mock
	private ArticleRepository articles;
	@Mock
	private ContentAssembler assembler;

	private TagServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new TagServiceImpl(tags, questionTags, articleTags, questions, articles, assembler);
	}

	private void activeTag() {
		Tag tag = mock(Tag.class);
		when(tag.getId()).thenReturn(TAG_ID);
		when(tag.getName()).thenReturn("Tim mạch");
		when(tags.findById(TAG_ID)).thenReturn(Optional.of(tag));
	}

	/** What the assembler loads for any page; the tests only differ in the maps they give it. */
	private void viewIs(ContentView view) {
		when(assembler.load(any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(view);
	}

	private static ContentView emptyView() {
		return new ContentView(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
	}

	private static Question question(String id, Instant createdAt) {
		Question question = new Question(AUTHOR, "Câu hỏi " + id.substring(0, 2), "Nội dung");
		ReflectionTestUtils.setField(question, "id", UUID.fromString(id));
		ReflectionTestUtils.setField(question, "createdAt", createdAt);
		return question;
	}

	private static Article article(String id, Instant createdAt) {
		Article article = new Article(AUTHOR, "Bài viết " + id.substring(0, 2), "Nội dung");
		ReflectionTestUtils.setField(article, "id", UUID.fromString(id));
		ReflectionTestUtils.setField(article, "createdAt", createdAt);
		return article;
	}

	@Test
	void aTagThatNeverExistedIsNotFound() {
		when(tags.findById(TAG_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.contents(VIEWER, TAG_ID, TagContentFilter.ALL, new CursorQuery(null, 20)))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
		verify(questions, never()).findFeedByTag(any(), any());
	}

	@Test
	void aDeletedTagStillListsTheContentsFiledUnderIt() {
		// BR-17: an Admin deleting the tag does not take the old questions and articles off it.
		activeTag();
		when(questions.findFeedByTag(eq(TAG_ID), any(Limit.class)))
			.thenReturn(List.of(question("11111111-1111-4111-8111-111111111111", T3)));
		when(articles.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of());
		viewIs(emptyView());

		TagContentsResponse response = service.contents(VIEWER, TAG_ID, TagContentFilter.ALL,
				new CursorQuery(null, 20));

		assertThat(response.items()).hasSize(1);
	}

	@Test
	void theResponseNamesTheTag() {
		activeTag();
		when(questions.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of());
		when(articles.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of());
		viewIs(emptyView());

		TagContentsResponse response = service.contents(VIEWER, TAG_ID, TagContentFilter.ALL,
				new CursorQuery(null, 20));

		assertThat(response.tag().id()).isEqualTo(TAG_ID);
		assertThat(response.tag().name()).isEqualTo("Tim mạch");
		assertThat(response.items()).isEmpty();
	}

	@Test
	void questionsAndArticlesAreMergedNewestFirstAndCutToThePage() {
		activeTag();
		Question newest = question("11111111-1111-4111-8111-111111111111", T3);
		Question oldest = question("22222222-2222-4222-8222-222222222222", T1);
		Article middle = article("33333333-3333-4333-8333-333333333333", T2);
		when(questions.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of(newest, oldest));
		when(articles.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of(middle));
		viewIs(emptyView());

		TagContentsResponse page = service.contents(VIEWER, TAG_ID, TagContentFilter.ALL, new CursorQuery(null, 2));

		assertThat(page.items()).extracting(TagContentItem::contentType)
			.containsExactly(ContentType.QUESTION, ContentType.ARTICLE);
		assertThat(page.hasMore()).isTrue();
		assertThat(page.nextCursor()).isEqualTo(new Cursor(T2, middle.getId()).encode());
	}

	@Test
	void theLastPageHasNoNextCursor() {
		activeTag();
		when(questions.findFeedByTag(eq(TAG_ID), any(Limit.class)))
			.thenReturn(List.of(question("11111111-1111-4111-8111-111111111111", T3)));
		when(articles.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of());
		viewIs(emptyView());

		TagContentsResponse page = service.contents(VIEWER, TAG_ID, TagContentFilter.ALL, new CursorQuery(null, 20));

		assertThat(page.items()).hasSize(1);
		assertThat(page.hasMore()).isFalse();
		assertThat(page.nextCursor()).isNull();
	}

	@Test
	void rowsWithTheSameTimestampFollowPostgresUuidOrderNotJavasSignedOrder() {
		activeTag();
		// As unsigned bytes ffff... is the larger id, so it comes first when sorting descending; Java's signed
		// UUID.compareTo would put it last.
		Question high = question("ffffffff-ffff-4fff-8fff-ffffffffffff", T2);
		Article low = article("00000000-0000-4000-8000-000000000000", T2);
		when(questions.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of(high));
		when(articles.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of(low));
		viewIs(emptyView());

		TagContentsResponse page = service.contents(VIEWER, TAG_ID, TagContentFilter.ALL, new CursorQuery(null, 20));

		assertThat(page.items()).extracting(TagContentItem::id).containsExactly(high.getId(), low.getId());
	}

	@Test
	void aCursorSelectsTheRowsAfterIt() {
		activeTag();
		Cursor cursor = new Cursor(T2, UUID.fromString("33333333-3333-4333-8333-333333333333"));
		when(questions.findFeedByTagAfter(eq(TAG_ID), eq(T2), eq(cursor.id()), any(Limit.class)))
			.thenReturn(List.of());
		when(articles.findFeedByTagAfter(eq(TAG_ID), eq(T2), eq(cursor.id()), any(Limit.class)))
			.thenReturn(List.of());
		viewIs(emptyView());

		TagContentsResponse page = service.contents(VIEWER, TAG_ID, TagContentFilter.ALL,
				new CursorQuery(cursor.encode(), 20));

		assertThat(page.items()).isEmpty();
		verify(questions, never()).findFeedByTag(any(), any());
		verify(articles, never()).findFeedByTag(any(), any());
	}

	@Test
	void theQuestionFilterNeverReadsArticles() {
		activeTag();
		when(questions.findFeedByTag(eq(TAG_ID), any(Limit.class)))
			.thenReturn(List.of(question("11111111-1111-4111-8111-111111111111", T3)));
		viewIs(emptyView());

		TagContentsResponse page = service.contents(VIEWER, TAG_ID, TagContentFilter.QUESTION,
				new CursorQuery(null, 20));

		assertThat(page.items()).extracting(TagContentItem::contentType).containsExactly(ContentType.QUESTION);
		verify(articles, never()).findFeedByTag(any(), any());
	}

	@Test
	void theArticleFilterNeverReadsQuestions() {
		activeTag();
		when(articles.findFeedByTag(eq(TAG_ID), any(Limit.class)))
			.thenReturn(List.of(article("33333333-3333-4333-8333-333333333333", T2)));
		viewIs(emptyView());

		TagContentsResponse page = service.contents(VIEWER, TAG_ID, TagContentFilter.ARTICLE,
				new CursorQuery(null, 20));

		assertThat(page.items()).extracting(TagContentItem::contentType).containsExactly(ContentType.ARTICLE);
		verify(questions, never()).findFeedByTag(any(), any());
	}

	@Test
	void eachItemCarriesTheFieldsOfTheContract() {
		activeTag();
		Question question = question("11111111-1111-4111-8111-111111111111", T3);
		Article article = article("33333333-3333-4333-8333-333333333333", T2);
		ReflectionTestUtils.setField(article, "score", 40);
		when(questions.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of(question));
		when(articles.findFeedByTag(eq(TAG_ID), any(Limit.class))).thenReturn(List.of(article));
		AuthorSummary author = new AuthorSummary(AUTHOR, "bs_lan", "BS Lan", null, true);
		Map<UUID, Engagement> engagement = Map.of(question.getId(),
				new Engagement(3, 0, 0, MyVote.NONE, true), article.getId(),
				new Engagement(11, 42, 2, MyVote.UPVOTE, false));
		viewIs(new ContentView(Map.of(AUTHOR, author), Map.of(), Map.of(article.getId(), 2), Map.of(), engagement,
				Map.of()));

		TagContentsResponse page = service.contents(VIEWER, TAG_ID, TagContentFilter.ALL, new CursorQuery(null, 20));

		TagContentItem first = page.items().get(0);
		assertThat(first.contentType()).isEqualTo(ContentType.QUESTION);
		assertThat(first.score()).isNull();
		assertThat(first.commentCount()).isEqualTo(3);
		assertThat(first.bookmarked()).isTrue();
		assertThat(first.edited()).isFalse();
		assertThat(first.author()).isEqualTo(author);
		assertThat(first.thumbnailUrl()).isNull();
		TagContentItem second = page.items().get(1);
		assertThat(second.contentType()).isEqualTo(ContentType.ARTICLE);
		assertThat(second.score()).isEqualTo(40);
		assertThat(second.commentCount()).isEqualTo(11);
		assertThat(second.bookmarked()).isFalse();
		assertThat(second.edited()).isTrue();
	}

}
