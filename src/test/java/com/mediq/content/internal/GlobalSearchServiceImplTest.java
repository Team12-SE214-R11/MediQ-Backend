package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ContentSearchService;
import com.mediq.content.DoctorHit;
import com.mediq.content.DoctorSearchLookup;
import com.mediq.content.SearchCategory;
import com.mediq.content.SearchRow;
import com.mediq.content.TagRepository;
import com.mediq.content.dto.SearchHit;
import com.mediq.content.dto.SearchHit.ResultType;
import com.mediq.content.entity.Tag;
import com.mediq.user.AuthorLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.domain.PageImpl;

@ExtendWith(MockitoExtension.class)
class GlobalSearchServiceImplTest {

	private static final UUID DOCTOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final Instant CREATED = Instant.parse("2026-10-05T08:00:00Z");

	@Mock
	private ContentSearchService content;
	@Mock
	private DoctorSearchLookup doctors;
	@Mock
	private TagRepository tags;
	@Mock
	private AuthorLookup authorLookup;

	private GlobalSearchServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new GlobalSearchServiceImpl(content, doctors, tags, authorLookup);
	}

	private static SearchHit hit(ResultType type, double relevance) {
		return SearchHit.content(type, UUID.randomUUID(), relevance, "t", "e", null, List.of(), CREATED);
	}

	private static PaginationResponse<SearchHit> page(long total, SearchHit... hits) {
		return new PaginationResponse<>(List.of(hits), 1, 100, total, 1);
	}

	private record Row(UUID id, double relevance) implements SearchRow {
		@Override
		public UUID getId() {
			return id;
		}

		@Override
		public double getRelevance() {
			return relevance;
		}
	}

	@Test
	void aSingleCategoryGoesStraightToItsSource() {
		PaginationResponse<SearchHit> expected = page(0);
		when(content.searchQuestions("tim", new PageQuery(1, 20))).thenReturn(expected);

		assertThat(service.search("tim", SearchCategory.QUESTIONS, new PageQuery(1, 20))).isSameAs(expected);
		verifyNoInteractions(doctors, tags);
	}

	@Test
	void doctorsAreFlatWithTheirIdentityAndSpecialty() {
		DoctorHit found = new DoctorHit(DOCTOR, "Tim mạch", "Bác sĩ", "BV Chợ Rẫy", 0.3, CREATED);
		when(doctors.searchDoctors(eq("lan"), eq("lan"), any()))
			.thenAnswer(inv -> new PageImpl<>(List.of(found), inv.getArgument(2), 1));
		AuthorSummary author = new AuthorSummary(DOCTOR, "bs_lan", "BS Nguyễn Lan", "https://media.test/a.webp", true);
		when(authorLookup.findAuthors(any())).thenReturn(Map.of(DOCTOR, author));

		PaginationResponse<SearchHit> result = service.search("lan", SearchCategory.DOCTORS, new PageQuery(1, 20));

		assertThat(result.items()).singleElement().satisfies(item -> {
			assertThat(item.resultType()).isEqualTo(ResultType.DOCTOR);
			assertThat(item.id()).isEqualTo(DOCTOR);
			assertThat(item.username()).isEqualTo("bs_lan");
			assertThat(item.displayName()).isEqualTo("BS Nguyễn Lan");
			assertThat(item.avatarUrl()).isEqualTo("https://media.test/a.webp");
			assertThat(item.verifiedDoctor()).isTrue();
			assertThat(item.suspended()).isFalse();
			assertThat(item.specialty()).isEqualTo("Tim mạch");
			assertThat(item.createdAt()).isEqualTo(CREATED);
			// The contract leaves these null for a doctor.
			assertThat(item.title()).isNull();
			assertThat(item.excerpt()).isNull();
			assertThat(item.author()).isNull();
			assertThat(item.tags()).isNull();
			assertThat(item.tagName()).isNull();
		});
		assertThat(result.totalItems()).isEqualTo(1);
	}

	@Test
	void tagsCarryTheirNameInTagName() {
		UUID tagId = UUID.randomUUID();
		Tag tag = mock(Tag.class);
		when(tag.getId()).thenReturn(tagId);
		when(tag.getName()).thenReturn("Tim mạch");
		when(tag.getCreatedAt()).thenReturn(CREATED);
		when(tags.searchRanked(eq("tim"), eq("tim"), any()))
			.thenAnswer(inv -> new PageImpl<>(List.<SearchRow>of(new Row(tagId, 0.2)), inv.getArgument(2), 1));
		when(tags.findAllById(any())).thenReturn(List.of(tag));

		PaginationResponse<SearchHit> result = service.search("tim", SearchCategory.TAGS, new PageQuery(1, 20));

		assertThat(result.items()).singleElement().satisfies(item -> {
			assertThat(item.resultType()).isEqualTo(ResultType.TAG);
			assertThat(item.tagName()).isEqualTo("Tim mạch");
			assertThat(item.createdAt()).isEqualTo(CREATED);
			assertThat(item.title()).isNull();
			assertThat(item.author()).isNull();
			assertThat(item.tags()).isNull();
		});
	}

	private void stubAll(SearchHit question, SearchHit article, SearchHit doctor, SearchHit tag) {
		when(content.searchQuestions(eq("tim"), any())).thenReturn(page(2, question, hit(ResultType.QUESTION, 0.1)));
		when(content.searchArticles(eq("tim"), any())).thenReturn(page(1, article));
		DoctorHit unused = new DoctorHit(doctor.id(), "s", "t", "w", doctor.relevanceScore(), CREATED);
		when(doctors.searchDoctors(eq("tim"), eq("tim"), any()))
			.thenAnswer(inv -> new PageImpl<>(List.of(unused), inv.getArgument(2), 1));
		when(authorLookup.findAuthors(any())).thenReturn(Map.of());
		when(tags.searchRanked(eq("tim"), eq("tim"), any()))
			.thenAnswer(inv -> new PageImpl<>(List.<SearchRow>of(new Row(tag.id(), tag.relevanceScore())),
					inv.getArgument(2), 1));
		Tag entity = mock(Tag.class);
		when(entity.getId()).thenReturn(tag.id());
		when(entity.getName()).thenReturn("Tim mạch");
		when(entity.getCreatedAt()).thenReturn(CREATED);
		when(tags.findAllById(any())).thenReturn(List.of(entity));
	}

	@Test
	void allMergesEveryCategoryByRelevanceAndPages() {
		SearchHit question = hit(ResultType.QUESTION, 0.5);
		SearchHit article = hit(ResultType.ARTICLE, 0.3);
		SearchHit doctor = hit(ResultType.DOCTOR, 0.4);
		SearchHit tag = hit(ResultType.TAG, 0.2);
		stubAll(question, article, doctor, tag);

		PaginationResponse<SearchHit> first = service.search("tim", SearchCategory.ALL, new PageQuery(1, 2));
		PaginationResponse<SearchHit> second = service.search("tim", SearchCategory.ALL, new PageQuery(2, 2));

		assertThat(first.items()).extracting(SearchHit::relevanceScore).containsExactly(0.5, 0.4);
		assertThat(second.items()).extracting(SearchHit::relevanceScore).containsExactly(0.3, 0.2);
		assertThat(first.totalItems()).isEqualTo(5);
		assertThat(first.totalPages()).isEqualTo(3);
		assertThat(second.page()).isEqualTo(2);
	}

	@Test
	void allRefusesPagesBeyondTheMergeWindow() {
		assertThatThrownBy(() -> service.search("tim", SearchCategory.ALL, new PageQuery(6, 20)))
			.isInstanceOfSatisfying(AppException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED);
				assertThat(ex.getErrors()).singleElement().satisfies(error -> {
					assertThat(error.field()).isEqualTo("page");
					assertThat(error.code()).isEqualTo(FieldErrorCode.OUT_OF_RANGE);
				});
			});
		verifyNoInteractions(content, doctors, tags);
	}

}
