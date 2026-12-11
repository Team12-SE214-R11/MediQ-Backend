package com.mediq.content.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.common.api.AuthorSummary;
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
import com.mediq.content.entity.Tag;
import com.mediq.user.AuthorLookup;
import com.mediq.user.UserHit;
import com.mediq.user.UserSearchLookup;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GlobalSearchServiceImpl implements GlobalSearchService {

	/**
	 * {@code ALL} loads the first {@code page * size} results of every category and merges them in memory, so it stops
	 * here: five pages of 20 are plenty for a search box, and a deeper search should pick a category. A page beyond
	 * it is empty, like a page after the last one (API-SOC-22), but the totals stay true.
	 * <p>shortcut: a page past the window is empty even when results exist there; list a single category for those.
	 */
	public static final int MAX_MERGED_WINDOW = 100;

	private static final Comparator<SearchHit> BEST_FIRST = Comparator
		.comparingDouble(SearchHit::relevanceScore)
		.reversed()
		.thenComparing(SearchHit::resultType)
		.thenComparing(SearchHit::id);

	private final ContentSearchService content;
	private final DoctorSearchLookup doctors;
	private final UserSearchLookup users;
	private final TagRepository tags;
	private final AuthorLookup authorLookup;

	public GlobalSearchServiceImpl(ContentSearchService content, DoctorSearchLookup doctors, UserSearchLookup users,
			TagRepository tags, AuthorLookup authorLookup) {
		this.content = content;
		this.doctors = doctors;
		this.users = users;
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
			case USERS -> PaginationResponse.from(userHits(q, false, query.toPageable()));
			case TAGS -> PaginationResponse.from(tagHits(q, query.toPageable()));
			case ALL -> merged(q, query);
		};
	}

	private PaginationResponse<SearchHit> merged(String q, PageQuery query) {
		int window = query.page() * query.size();
		if (window > MAX_MERGED_WINDOW) {
			return emptyPageWithTotals(q, query);
		}
		PageQuery top = new PageQuery(1, window);
		PaginationResponse<SearchHit> questions = content.searchQuestions(q, top);
		PaginationResponse<SearchHit> articles = content.searchArticles(q, top);
		Page<SearchHit> doctorPage = doctorHits(q, top.toPageable());
		Page<SearchHit> userPage = userHits(q, true, top.toPageable());
		Page<SearchHit> tagPage = tagHits(q, top.toPageable());

		List<SearchHit> all = new ArrayList<>();
		all.addAll(questions.items());
		all.addAll(articles.items());
		all.addAll(doctorPage.getContent());
		all.addAll(userPage.getContent());
		all.addAll(tagPage.getContent());
		all.sort(BEST_FIRST);

		int from = Math.min((query.page() - 1) * query.size(), all.size());
		int to = Math.min(from + query.size(), all.size());
		long total = questions.totalItems() + articles.totalItems() + doctorPage.getTotalElements()
				+ userPage.getTotalElements() + tagPage.getTotalElements();
		int totalPages = (int) ((total + query.size() - 1) / query.size());
		return new PaginationResponse<>(List.copyOf(all.subList(from, to)), query.page(), query.size(), total,
				totalPages);
	}

	/** No items, but the totals of every category (one row each), so the client can still show the page count. */
	private PaginationResponse<SearchHit> emptyPageWithTotals(String q, PageQuery query) {
		PageQuery one = new PageQuery(1, 1);
		long total = content.searchQuestions(q, one).totalItems() + content.searchArticles(q, one).totalItems()
				+ doctorHits(q, one.toPageable()).getTotalElements()
				+ userHits(q, true, one.toPageable()).getTotalElements()
				+ tagHits(q, one.toPageable()).getTotalElements();
		int totalPages = (int) ((total + query.size() - 1) / query.size());
		return new PaginationResponse<>(List.of(), query.page(), query.size(), total, totalPages);
	}

	/** {@code excludeDoctors}: in {@code ALL} the doctors are listed as DOCTOR already, so they are not USER too. */
	private Page<SearchHit> userHits(String q, boolean excludeDoctors, Pageable pageable) {
		Page<UserHit> page = users.searchUsers(q, ContentText.escapeLike(q), excludeDoctors, pageable);
		Map<UUID, AuthorSummary> authors = authorLookup
			.findAuthors(page.getContent().stream().map(UserHit::accountId).collect(Collectors.toSet()));
		return page.map(hit -> SearchHit.user(hit.accountId(), hit.relevance(), authors.get(hit.accountId()),
				hit.suspended(), hit.createdAt()));
	}

	private Page<SearchHit> doctorHits(String q, Pageable pageable) {
		Page<DoctorHit> page = doctors.searchDoctors(q, ContentText.escapeLike(q), pageable);
		Map<UUID, AuthorSummary> authors = authorLookup
			.findAuthors(page.getContent().stream().map(DoctorHit::accountId).collect(Collectors.toSet()));
		return page.map(hit -> SearchHit.doctor(hit.accountId(), hit.relevance(), authors.get(hit.accountId()),
				hit.specialty(), hit.createdAt()));
	}

	private Page<SearchHit> tagHits(String q, Pageable pageable) {
		Page<SearchRow> page = tags.searchRanked(q, ContentText.escapeLike(q), pageable);
		Map<UUID, Tag> byId = tags.findAllById(page.getContent().stream().map(SearchRow::getId).toList())
			.stream()
			.collect(Collectors.toMap(Tag::getId, Function.identity()));
		return page.map(row -> {
			Tag tag = byId.get(row.getId());
			return SearchHit.tag(row.getId(), row.getRelevance(), tag.getName(), tag.getCreatedAt());
		});
	}

}
