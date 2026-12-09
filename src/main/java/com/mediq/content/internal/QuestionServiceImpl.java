package com.mediq.content.internal;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.Cursor;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.ContentEngagementLookup.Engagement;
import com.mediq.content.ContentEngagementLookup.Kind;
import com.mediq.content.QuestionRepository;
import com.mediq.content.QuestionService;
import com.mediq.content.QuestionTagRepository;
import com.mediq.content.RevisionRepository;
import com.mediq.content.TagRow;
import com.mediq.content.dto.QuestionDetail;
import com.mediq.content.dto.QuestionSummary;
import com.mediq.content.dto.SaveQuestionRequest;
import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Image;
import com.mediq.content.entity.Question;
import com.mediq.content.entity.QuestionTag;
import com.mediq.content.entity.Revision;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QuestionServiceImpl implements QuestionService {

	private final QuestionRepository questions;
	private final QuestionTagRepository questionTags;
	private final RevisionRepository revisions;
	private final ContentTagSupport tagSupport;
	private final ContentImageSupport imageSupport;
	private final ContentAssembler assembler;
	private final ApplicationEventPublisher events;

	public QuestionServiceImpl(QuestionRepository questions, QuestionTagRepository questionTags,
			RevisionRepository revisions, ContentTagSupport tagSupport, ContentImageSupport imageSupport,
			ContentAssembler assembler, ApplicationEventPublisher events) {
		this.questions = questions;
		this.questionTags = questionTags;
		this.revisions = revisions;
		this.tagSupport = tagSupport;
		this.imageSupport = imageSupport;
		this.assembler = assembler;
		this.events = events;
	}

	@Override
	@Transactional(readOnly = true)
	public CursorPaginationResponse<QuestionSummary> list(UUID viewerId, UUID tagId, CursorQuery query) {
		Optional<Cursor> after = query.after();
		Limit limit = Limit.of(query.fetchSize());
		List<Question> rows;
		if (tagId == null) {
			rows = after.isPresent() ? questions.findFeedAfter(after.get().createdAt(), after.get().id(), limit)
					: questions.findFeed(limit);
		}
		else {
			rows = after.isPresent()
					? questions.findFeedByTagAfter(tagId, after.get().createdAt(), after.get().id(), limit)
					: questions.findFeedByTag(tagId, limit);
		}
		ContentView view = view(rows, viewerId);
		return CursorPaginationResponse.of(rows, query, question -> toSummary(question, view),
				question -> new Cursor(question.getCreatedAt(), question.getId()));
	}

	@Override
	@Transactional(readOnly = true)
	public QuestionDetail get(UUID viewerId, UUID questionId) {
		return detail(viewerId, questionId);
	}

	@Override
	@Transactional
	public QuestionDetail create(UUID authorId, SaveQuestionRequest request) {
		List<UUID> tagIds = ContentTagSupport.requireDistinct("tagIds", request.tagIds());
		List<UUID> imageIds = ContentTagSupport.requireDistinct("imageIds", request.imageIdsOrEmpty());
		tagSupport.requireAttachable(tagIds, Set.of());

		Question question = questions.saveAndFlush(new Question(authorId, request.title(), request.body()));
		questionTags.saveAll(tagIds.stream().map(tagId -> new QuestionTag(question.getId(), tagId)).toList());
		imageSupport.sync(Image.OwnerType.QUESTION, question.getId(), authorId, imageIds);
		revisions.save(new Revision(authorId, Revision.ContentType.QUESTION, question.getId(), 1, request.title(),
				request.body(), imageIds));
		return detail(authorId, question.getId());
	}

	@Override
	@Transactional
	public QuestionDetail edit(UUID editorId, UUID questionId, SaveQuestionRequest request) {
		Question question = questions.lockActiveById(questionId).orElseThrow(AppException::notFound);
		if (!question.getAuthorId().equals(editorId)) {
			throw AppException.notOwner();
		}
		List<UUID> tagIds = ContentTagSupport.requireDistinct("tagIds", request.tagIds());
		List<UUID> imageIds = ContentTagSupport.requireDistinct("imageIds", request.imageIdsOrEmpty());

		Set<UUID> attached = new HashSet<>(questionTags.findTagIds(questionId));
		tagSupport.requireAttachable(tagIds, attached);
		Set<UUID> wanted = new LinkedHashSet<>(tagIds);
		Set<UUID> removed = new HashSet<>(attached);
		removed.removeAll(wanted);
		if (!removed.isEmpty()) {
			questionTags.deleteTags(questionId, removed);
		}
		questionTags.saveAll(wanted.stream()
			.filter(tagId -> !attached.contains(tagId))
			.map(tagId -> new QuestionTag(questionId, tagId))
			.toList());

		imageSupport.sync(Image.OwnerType.QUESTION, questionId, editorId, imageIds);
		int number = revisions.findMaxNumber(Revision.ContentType.QUESTION, questionId) + 1;
		revisions.save(new Revision(editorId, Revision.ContentType.QUESTION, questionId, number, request.title(),
				request.body(), imageIds));
		// Clears the persistence context, so the detail below is read afresh (with the new updated_at).
		questions.saveText(questionId, request.title(), request.body());
		return detail(editorId, questionId);
	}

	@Override
	@Transactional
	public void delete(UUID requesterId, UUID questionId) {
		Question question = questions.lockActiveById(questionId).orElseThrow(AppException::notFound);
		if (!question.getAuthorId().equals(requesterId)) {
			throw AppException.notOwner();
		}
		question.markDeleted(Instant.now(), DeleteReason.USER_DELETED);
		questions.saveAndFlush(question);
		events.publishEvent(new ContentDeletedEvent(Revision.ContentType.QUESTION, questionId, requesterId,
				DeleteReason.USER_DELETED));
	}

	private QuestionDetail detail(UUID viewerId, UUID questionId) {
		Question question = questions.findByIdAndDeletedAtIsNull(questionId).orElseThrow(AppException::notFound);
		ContentView view = view(List.of(question), viewerId);
		Engagement engagement = view.engagement(questionId);
		return new QuestionDetail(question.getId(), question.getTitle(), question.getBody(), question.getStatus(),
				view.author(question.getAuthorId()), view.tags(questionId), view.images(questionId),
				engagement.commentCount(), view.revisionCount(questionId), view.edited(questionId),
				engagement.bookmarked(), question.getCreatedAt(), question.getUpdatedAt());
	}

	private ContentView view(List<Question> rows, UUID viewerId) {
		List<UUID> ids = rows.stream().map(Question::getId).toList();
		List<UUID> authorIds = rows.stream().map(Question::getAuthorId).distinct().toList();
		List<TagRow> tagRows = ids.isEmpty() ? List.of() : questionTags.findTagRows(ids);
		return assembler.load(Revision.ContentType.QUESTION, Kind.QUESTION, ids, authorIds, tagRows, viewerId, false);
	}

	private QuestionSummary toSummary(Question question, ContentView view) {
		UUID id = question.getId();
		Engagement engagement = view.engagement(id);
		return new QuestionSummary(id, question.getTitle(), ContentText.excerpt(question.getBody()),
				view.author(question.getAuthorId()), view.tags(id), view.thumbnailUrl(id), engagement.commentCount(),
				view.edited(id), engagement.bookmarked(), question.getCreatedAt(), question.getUpdatedAt());
	}

}
