package com.mediq.content.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.Cursor;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ArticleTagRepository;
import com.mediq.content.QuestionRepository;
import com.mediq.content.QuestionTagRepository;
import com.mediq.content.TagCount;
import com.mediq.content.TagRepository;
import com.mediq.content.TagRow;
import com.mediq.content.TagService;
import com.mediq.content.dto.TagContentItem;
import com.mediq.content.dto.TagContentItem.ContentType;
import com.mediq.content.dto.TagItem;
import com.mediq.content.dto.TagSummary;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.Question;
import com.mediq.content.entity.Tag;
import com.mediq.user.AuthorLookup;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TagServiceImpl implements TagService {

	private final TagRepository tags;
	private final QuestionTagRepository questionTags;
	private final ArticleTagRepository articleTags;
	private final QuestionRepository questions;
	private final ArticleRepository articles;
	private final AuthorLookup authorLookup;

	public TagServiceImpl(TagRepository tags, QuestionTagRepository questionTags, ArticleTagRepository articleTags,
			QuestionRepository questions, ArticleRepository articles, AuthorLookup authorLookup) {
		this.tags = tags;
		this.questionTags = questionTags;
		this.articleTags = articleTags;
		this.questions = questions;
		this.articles = articles;
		this.authorLookup = authorLookup;
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<TagItem> list(String q, PageQuery query) {
		var pageable = query.toPageable(Sort.by("name").ascending().and(Sort.by("id").ascending()));
		Page<Tag> page = q == null || q.isBlank() ? tags.findByDeletedAtIsNull(pageable)
				: tags.searchActive(ContentText.escapeLike(q), pageable);

		List<UUID> ids = page.getContent().stream().map(Tag::getId).toList();
		Map<UUID, Long> counts = new HashMap<>();
		if (!ids.isEmpty()) {
			for (TagCount count : questionTags.countActiveByTag(ids)) {
				counts.merge(count.tagId(), count.count(), Long::sum);
			}
			for (TagCount count : articleTags.countActiveByTag(ids)) {
				counts.merge(count.tagId(), count.count(), Long::sum);
			}
		}
		return PaginationResponse.from(page,
				tag -> new TagItem(tag.getId(), tag.getName(), counts.getOrDefault(tag.getId(), 0L), tag.getCreatedAt()));
	}

	/**
	 * Loads one page worth of rows (plus one) from each table and merges them. Both lists are already in
	 * {@code (created_at, id)} descending order, so the first {@code size + 1} of the merge are exactly the first
	 * {@code size + 1} of the union.
	 */
	@Override
	@Transactional(readOnly = true)
	public CursorPaginationResponse<TagContentItem> contents(UUID tagId, CursorQuery query) {
		tags.findById(tagId).filter(tag -> tag.getDeletedAt() == null).orElseThrow(AppException::notFound);

		Optional<Cursor> after = query.after();
		Limit limit = Limit.of(query.fetchSize());
		List<Question> questionRows = after.isPresent()
				? questions.findFeedByTagAfter(tagId, after.get().createdAt(), after.get().id(), limit)
				: questions.findFeedByTag(tagId, limit);
		List<Article> articleRows = after.isPresent()
				? articles.findFeedByTagAfter(tagId, after.get().createdAt(), after.get().id(), limit)
				: articles.findFeedByTag(tagId, limit);

		List<Row> merged = Stream
			.concat(questionRows.stream()
				.map(q -> new Row(ContentType.QUESTION, q.getId(), q.getAuthorId(), q.getTitle(), q.getBody(),
						q.getCreatedAt(), q.getUpdatedAt())),
					articleRows.stream()
						.map(a -> new Row(ContentType.ARTICLE, a.getId(), a.getAuthorId(), a.getTitle(), a.getBody(),
								a.getCreatedAt(), a.getUpdatedAt())))
			.sorted(NEWEST_FIRST)
			.limit(query.fetchSize())
			.toList();

		Map<UUID, AuthorSummary> authors = authorLookup
			.findAuthors(merged.stream().map(Row::authorId).collect(Collectors.toSet()));
		Map<UUID, List<TagSummary>> tagsOf = new HashMap<>();
		List<UUID> questionIds = idsOf(merged, ContentType.QUESTION);
		List<UUID> articleIds = idsOf(merged, ContentType.ARTICLE);
		addTags(tagsOf, questionIds.isEmpty() ? List.of() : questionTags.findTagRows(questionIds));
		addTags(tagsOf, articleIds.isEmpty() ? List.of() : articleTags.findTagRows(articleIds));

		return CursorPaginationResponse.of(merged, query,
				row -> new TagContentItem(row.type(), row.id(), row.title(), ContentText.excerpt(row.body()),
						authors.get(row.authorId()), tagsOf.getOrDefault(row.id(), List.of()), row.createdAt(),
						row.updatedAt()),
				row -> new Cursor(row.createdAt(), row.id()));
	}

	private static List<UUID> idsOf(List<Row> rows, ContentType type) {
		List<UUID> ids = new ArrayList<>();
		for (Row row : rows) {
			if (row.type() == type) {
				ids.add(row.id());
			}
		}
		return ids;
	}

	private static void addTags(Map<UUID, List<TagSummary>> target, List<TagRow> rows) {
		for (TagRow row : rows) {
			target.computeIfAbsent(row.contentId(), id -> new ArrayList<>()).add(new TagSummary(row.tagId(), row.name()));
		}
	}

	/** Newest first; equal timestamps by id in PostgreSQL's {@code uuid} order (unsigned bytes), as the cursor does. */
	private static final Comparator<Row> NEWEST_FIRST = (a, b) -> {
		int byTime = b.createdAt().compareTo(a.createdAt());
		if (byTime != 0) {
			return byTime;
		}
		int byHigh = Long.compareUnsigned(b.id().getMostSignificantBits(), a.id().getMostSignificantBits());
		return byHigh != 0 ? byHigh
				: Long.compareUnsigned(b.id().getLeastSignificantBits(), a.id().getLeastSignificantBits());
	};

	private record Row(ContentType type, UUID id, UUID authorId, String title, String body, java.time.Instant createdAt,
			java.time.Instant updatedAt) {
	}

}
