package com.mediq.content.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ContentSearchService;
import com.mediq.content.DoctorHit;
import com.mediq.content.DoctorSearchLookup;
import com.mediq.content.GlobalSearchService;
import com.mediq.content.SearchCategory;
import com.mediq.content.SearchRow;
import com.mediq.content.TagRepository;
import com.mediq.content.dto.SearchHit;
import com.mediq.content.dto.SearchHit.ResultType;
import com.mediq.content.entity.Tag;
import com.mediq.user.AuthorLookup;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GlobalSearchServiceImpl implements GlobalSearchService {

	/**
	 * {@code ALL} loads the first {@code page * size} results of every category and merges them in memory, so it stops
	 * here: five pages of 20 are plenty for a search box, and a deeper search should pick a category.
	 */
	public static final int MAX_MERGED_WINDOW = 100;

	private static final String SEPARATOR = " · ";

	private static final Comparator<SearchHit> BEST_FIRST = Comparator
		.comparingDouble(SearchHit::relevanceScore)
		.reversed()
		.thenComparing(SearchHit::resultType)
		.thenComparing(SearchHit::id);

	private final ContentSearchService content;
	private final DoctorSearchLookup doctors;
	private final TagRepository tags;
	private final AuthorLookup authorLookup;

	public GlobalSearchServiceImpl(ContentSearchService content, DoctorSearchLookup doctors, TagRepository tags,
			AuthorLookup authorLookup) {
		this.content = content;
		this.doctors = doctors;
		this.tags = tags;
		this.authorLookup = authorLookup;
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<SearchHit> search(String q, SearchCategory category, PageQuery query) {
		return switch (category) {
			case QUESTIONS -> content.searchQuestions(q, query);
			case ARTICLES -> content.searchArticles(q, query);
			case DOCTORS -> PaginationResponse.from(doctorHits(q, query.toPageable()));
			case TAGS -> PaginationResponse.from(tagHits(q, query.toPageable()));
			case ALL -> merged(q, query);
		};
	}

	private PaginationResponse<SearchHit> merged(String q, PageQuery query) {
		int window = query.page() * query.size();
		if (window > MAX_MERGED_WINDOW) {
			throw AppException.validation("page", FieldErrorCode.OUT_OF_RANGE);
		}
		PageQuery top = new PageQuery(1, window);
		PaginationResponse<SearchHit> questions = content.searchQuestions(q, top);
		PaginationResponse<SearchHit> articles = content.searchArticles(q, top);
		Page<SearchHit> doctorPage = doctorHits(q, top.toPageable());
		Page<SearchHit> tagPage = tagHits(q, top.toPageable());

		List<SearchHit> all = new ArrayList<>();
		all.addAll(questions.items());
		all.addAll(articles.items());
		all.addAll(doctorPage.getContent());
		all.addAll(tagPage.getContent());
		all.sort(BEST_FIRST);

		int from = Math.min((query.page() - 1) * query.size(), all.size());
		int to = Math.min(from + query.size(), all.size());
		long total = questions.totalItems() + articles.totalItems() + doctorPage.getTotalElements()
				+ tagPage.getTotalElements();
		int totalPages = (int) ((total + query.size() - 1) / query.size());
		return new PaginationResponse<>(List.copyOf(all.subList(from, to)), query.page(), query.size(), total,
				totalPages);
	}

	private Page<SearchHit> doctorHits(String q, Pageable pageable) {
		Page<DoctorHit> page = doctors.searchDoctors(q, ContentText.escapeLike(q), pageable);
		Map<UUID, AuthorSummary> authors = authorLookup
			.findAuthors(page.getContent().stream().map(DoctorHit::accountId).collect(Collectors.toSet()));
		return page.map(hit -> {
			AuthorSummary author = authors.get(hit.accountId());
			String title = author == null ? "" : author.displayName();
			String excerpt = hit.professionalTitle() + SEPARATOR + hit.specialty() + SEPARATOR + hit.workplace();
			return new SearchHit(ResultType.DOCTOR, hit.accountId(), hit.relevance(), title, excerpt, author,
					List.of());
		});
	}

	private Page<SearchHit> tagHits(String q, Pageable pageable) {
		Page<SearchRow> page = tags.searchRanked(q, ContentText.escapeLike(q), pageable);
		Map<UUID, Tag> byId = tags.findAllById(page.getContent().stream().map(SearchRow::getId).toList())
			.stream()
			.collect(Collectors.toMap(Tag::getId, Function.identity()));
		return page.map(row -> new SearchHit(ResultType.TAG, row.getId(), row.getRelevance(),
				byId.get(row.getId()).getName(), null, null, List.of()));
	}

}
