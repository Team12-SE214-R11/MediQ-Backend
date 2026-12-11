package com.mediq.content.internal;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import com.mediq.common.api.AppException;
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
import com.mediq.content.TagAlreadyExistsException;
import com.mediq.content.TagContentFilter;
import com.mediq.content.TagService;
import com.mediq.content.ContentEngagementLookup.Engagement;
import com.mediq.content.ContentEngagementLookup.Kind;
import com.mediq.content.dto.TagContentItem;
import com.mediq.content.dto.TagContentItem.ContentType;
import com.mediq.content.dto.TagContentsResponse;
import com.mediq.content.dto.TagItem;
import com.mediq.content.dto.TagSummary;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.Question;
import com.mediq.content.entity.Revision;
import com.mediq.content.entity.Tag;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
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
	private final ContentAssembler assembler;

	public TagServiceImpl(TagRepository tags, QuestionTagRepository questionTags, ArticleTagRepository articleTags,
			QuestionRepository questions, ArticleRepository articles, ContentAssembler assembler) {
		this.tags = tags;
		this.questionTags = questionTags;
		this.articleTags = articleTags;
		this.questions = questions;
		this.articles = articles;
		this.assembler = assembler;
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
	 * {@code size + 1} of the union. The tag itself may be deleted: the queries look at the content-tag links only, so
	 * the old contents stay reachable (BR-17).
	 */
	@Override
	@Transactional(readOnly = true)
	public TagContentsResponse contents(UUID viewerId, UUID tagId, TagContentFilter filter, CursorQuery query) {
		Tag tag = tags.findById(tagId).orElseThrow(AppException::notFound);

		Optional<Cursor> after = query.after();
		Limit limit = Limit.of(query.fetchSize());
		List<Question> questionRows = !filter.includesQuestions() ? List.of()
				: after.isPresent() ? questions.findFeedByTagAfter(tagId, after.get().createdAt(), after.get().id(), limit)
						: questions.findFeedByTag(tagId, limit);
		List<Article> articleRows = !filter.includesArticles() ? List.of()
				: after.isPresent() ? articles.findFeedByTagAfter(tagId, after.get().createdAt(), after.get().id(), limit)
						: articles.findFeedByTag(tagId, limit);

		List<Row> merged = Stream
			.concat(questionRows.stream()
				.map(q -> new Row(ContentType.QUESTION, q.getId(), q.getAuthorId(), q.getTitle(), q.getBody(), null,
						q.getCreatedAt())),
					articleRows.stream()
						.map(a -> new Row(ContentType.ARTICLE, a.getId(), a.getAuthorId(), a.getTitle(), a.getBody(),
								a.getScore(), a.getCreatedAt())))
			.sorted(NEWEST_FIRST)
			.limit(query.fetchSize())
			.toList();

		ContentView questionView = viewOf(merged, ContentType.QUESTION, viewerId);
		ContentView articleView = viewOf(merged, ContentType.ARTICLE, viewerId);

		CursorPaginationResponse<TagContentItem> page = CursorPaginationResponse.of(merged, query, row -> {
			ContentView view = row.type() == ContentType.QUESTION ? questionView : articleView;
			Engagement engagement = view.engagement(row.id());
			return new TagContentItem(row.type(), row.id(), row.title(), ContentText.excerpt(row.body()),
					view.author(row.authorId()), view.tags(row.id()), view.thumbnailUrl(row.id()),
					engagement.commentCount(), row.score(), view.edited(row.id()), engagement.bookmarked(),
					row.createdAt());
		}, row -> new Cursor(row.createdAt(), row.id()));
		return TagContentsResponse.of(new TagSummary(tag.getId(), tag.getName()), page);
	}

	/** The related data (authors, tags, images, engagement) of the rows of one kind, in a fixed number of queries. */
	private ContentView viewOf(List<Row> rows, ContentType type, UUID viewerId) {
		List<Row> own = rows.stream().filter(row -> row.type() == type).toList();
		List<UUID> ids = own.stream().map(Row::id).toList();
		List<UUID> authorIds = own.stream().map(Row::authorId).distinct().toList();
		boolean question = type == ContentType.QUESTION;
		List<TagRow> tagRows = ids.isEmpty() ? List.of()
				: question ? questionTags.findTagRows(ids) : articleTags.findTagRows(ids);
		return assembler.load(question ? Revision.ContentType.QUESTION : Revision.ContentType.ARTICLE,
				question ? Kind.QUESTION : Kind.ARTICLE, ids, authorIds, tagRows, viewerId, false);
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

	private record Row(ContentType type, UUID id, UUID authorId, String title, String body, Integer score,
			Instant createdAt) {
	}

	private static final String ACTIVE_NAME_UNIQUE_INDEX = "uq_tags_name_active";

	/** Creates and flushes a new active tag, translating concurrent unique index violations. */
	@Override
	@Transactional
	public TagView createTag(String name) {
		if (tags.existsByNameIgnoreCaseAndDeletedAtIsNull(name)) {
			throw new TagAlreadyExistsException(name);
		}
		try {
			Tag saved = tags.saveAndFlush(new Tag(name));
			return new TagView(saved.getId(), saved.getName());
		}
		catch (DataIntegrityViolationException ex) {
			if (isUniqueNameViolation(ex)) {
				throw new TagAlreadyExistsException(name);
			}
			throw ex;
		}
	}

	/** Soft-deletes an active tag, or throws 404 {@code NOT_FOUND} if absent or already deleted. */
	@Override
	@Transactional
	public void deleteTag(UUID tagId) {
		Tag tag = tags.findByIdAndDeletedAtIsNull(tagId).orElseThrow(AppException::notFound);
		tag.markDeleted(Instant.now());
		tags.saveAndFlush(tag);
	}

	private static boolean isUniqueNameViolation(DataIntegrityViolationException ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException cve && cve.getConstraintName() != null
					&& cve.getConstraintName().toLowerCase().contains(ACTIVE_NAME_UNIQUE_INDEX)) {
				return true;
			}
			if (cause.getMessage() != null && cause.getMessage().toLowerCase().contains(ACTIVE_NAME_UNIQUE_INDEX)) {
				return true;
			}
		}
		return false;
	}

}
