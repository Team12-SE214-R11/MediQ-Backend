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
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.ContentEngagementLookup.Engagement;
import com.mediq.content.ContentEngagementLookup.Kind;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ArticleService;
import com.mediq.content.ArticleTagRepository;
import com.mediq.content.RevisionRepository;
import com.mediq.content.TagRow;
import com.mediq.content.dto.ArticleDetail;
import com.mediq.content.dto.ArticleSummary;
import com.mediq.content.dto.SaveArticleRequest;
import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Image;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.ArticleTag;
import com.mediq.content.entity.Revision;

import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArticleServiceImpl implements ArticleService {

	private final ArticleRepository articles;
	private final ArticleTagRepository articleTags;
	private final RevisionRepository revisions;
	private final ContentTagSupport tagSupport;
	private final ContentImageSupport imageSupport;
	private final ContentAssembler assembler;
	private final ApplicationEventPublisher events;
	private final UserAccountService userAccounts;

	public ArticleServiceImpl(ArticleRepository articles, ArticleTagRepository articleTags,
			RevisionRepository revisions, ContentTagSupport tagSupport, ContentImageSupport imageSupport,
			ContentAssembler assembler, ApplicationEventPublisher events, UserAccountService userAccounts) {
		this.articles = articles;
		this.articleTags = articleTags;
		this.revisions = revisions;
		this.tagSupport = tagSupport;
		this.imageSupport = imageSupport;
		this.assembler = assembler;
		this.events = events;
		this.userAccounts = userAccounts;
	}

	@Override
	@Transactional(readOnly = true)
	public CursorPaginationResponse<ArticleSummary> list(UUID viewerId, UUID tagId, CursorQuery query) {
		Optional<Cursor> after = query.after();
		Limit limit = Limit.of(query.fetchSize());
		List<Article> rows;
		if (tagId == null) {
			rows = after.isPresent() ? articles.findFeedAfter(after.get().createdAt(), after.get().id(), limit)
					: articles.findFeed(limit);
		}
		else {
			rows = after.isPresent()
					? articles.findFeedByTagAfter(tagId, after.get().createdAt(), after.get().id(), limit)
					: articles.findFeedByTag(tagId, limit);
		}
		return page(rows, viewerId, query);
	}

	@Override
	@Transactional(readOnly = true)
	public CursorPaginationResponse<ArticleSummary> listByAuthor(UUID viewerId, UUID authorId, UUID tagId,
			CursorQuery query) {
		Optional<Cursor> after = query.after();
		Limit limit = Limit.of(query.fetchSize());
		List<Article> rows;
		if (tagId == null) {
			rows = after.isPresent()
					? articles.findFeedByAuthorAfter(authorId, after.get().createdAt(), after.get().id(), limit)
					: articles.findFeedByAuthor(authorId, limit);
		}
		else {
			rows = after.isPresent()
					? articles.findFeedByAuthorAndTagAfter(authorId, tagId, after.get().createdAt(), after.get().id(),
							limit)
					: articles.findFeedByAuthorAndTag(authorId, tagId, limit);
		}
		return page(rows, viewerId, query);
	}

	private CursorPaginationResponse<ArticleSummary> page(List<Article> rows, UUID viewerId, CursorQuery query) {
		ContentView view = view(rows, viewerId);
		return CursorPaginationResponse.of(rows, query, article -> toSummary(article, view),
				article -> new Cursor(article.getCreatedAt(), article.getId()));
	}

	@Override
	@Transactional(readOnly = true)
	public ArticleDetail get(UUID viewerId, UUID articleId) {
		return detail(viewerId, articleId);
	}

	@Override
	@Transactional
	public ArticleDetail create(UUID authorId, SaveArticleRequest request) {
		requireVerifiedDoctor(authorId);
		List<UUID> tagIds = ContentTagSupport.requireDistinct("tagIds", request.tagIds());
		List<UUID> imageIds = ContentTagSupport.requireDistinct("imageIds", request.imageIdsOrEmpty());
		tagSupport.requireAttachable(tagIds, Set.of());

		Article article = articles.saveAndFlush(new Article(authorId, request.title(), request.body()));
		articleTags.saveAll(tagIds.stream().map(tagId -> new ArticleTag(article.getId(), tagId)).toList());
		imageSupport.sync(Image.OwnerType.ARTICLE, article.getId(), authorId, imageIds);
		revisions.save(new Revision(authorId, Revision.ContentType.ARTICLE, article.getId(), 1, request.title(),
				request.body(), imageIds));
		return detail(authorId, article.getId());
	}

	@Override
	@Transactional
	public ArticleDetail edit(UUID editorId, UUID articleId, SaveArticleRequest request) {
		requireVerifiedDoctor(editorId);
		// Ownership was checked before the call (OwnershipChecker, 403 NOT_OWNER); the lock only serialises edits.
		articles.lockActiveById(articleId).orElseThrow(AppException::notFound);
		List<UUID> tagIds = ContentTagSupport.requireDistinct("tagIds", request.tagIds());
		List<UUID> imageIds = ContentTagSupport.requireDistinct("imageIds", request.imageIdsOrEmpty());

		Set<UUID> attached = new HashSet<>(articleTags.findTagIds(articleId));
		tagSupport.requireAttachable(tagIds, attached);
		Set<UUID> wanted = new LinkedHashSet<>(tagIds);
		Set<UUID> removed = new HashSet<>(attached);
		removed.removeAll(wanted);
		if (!removed.isEmpty()) {
			articleTags.deleteTags(articleId, removed);
		}
		articleTags.saveAll(wanted.stream()
			.filter(tagId -> !attached.contains(tagId))
			.map(tagId -> new ArticleTag(articleId, tagId))
			.toList());

		imageSupport.sync(Image.OwnerType.ARTICLE, articleId, editorId, imageIds);
		int number = revisions.findMaxNumber(Revision.ContentType.ARTICLE, articleId) + 1;
		revisions.save(new Revision(editorId, Revision.ContentType.ARTICLE, articleId, number, request.title(),
				request.body(), imageIds));
		// Clears the persistence context, so the detail below is read afresh (with the new updated_at).
		articles.saveText(articleId, request.title(), request.body());
		return detail(editorId, articleId);
	}

	@Override
	@Transactional
	public void delete(UUID requesterId, UUID articleId) {
		requireVerifiedDoctor(requesterId);
		Article article = articles.lockActiveById(articleId).orElseThrow(AppException::notFound);
		article.markDeleted(Instant.now(), DeleteReason.USER_DELETED);
		articles.saveAndFlush(article);
		events.publishEvent(new ContentDeletedEvent(Revision.ContentType.ARTICLE, articleId, requesterId,
				DeleteReason.USER_DELETED));
	}

	private ArticleDetail detail(UUID viewerId, UUID articleId) {
		Article article = articles.findByIdAndDeletedAtIsNull(articleId).orElseThrow(AppException::notFound);
		ContentView view = view(List.of(article), viewerId, true);
		Engagement engagement = view.engagement(articleId);
		return new ArticleDetail(article.getId(), article.getTitle(), article.getBody(), article.getStatus(),
				view.author(article.getAuthorId()), view.specialty(article.getAuthorId()), view.tags(articleId),
				view.images(articleId), engagement.upvoteCount(), engagement.downvoteCount(), article.getScore(),
				engagement.myVote(), engagement.commentCount(), view.revisionCount(articleId),
				view.edited(articleId), engagement.bookmarked(), article.getCreatedAt(), article.getUpdatedAt());
	}

	/** BR-06 is checked on the stored role, not the token: a revoked doctor may still hold a valid token. */
	private void requireVerifiedDoctor(UUID accountId) {
		boolean allowed = userAccounts.findActiveOrSuspendedById(accountId)
			.filter(account -> account.status() == AccountStatus.ACTIVE && account.role() == Role.VERIFIED_DOCTOR)
			.isPresent();
		if (!allowed) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
	}

	private ContentView view(List<Article> rows, UUID viewerId) {
		return view(rows, viewerId, false);
	}

	private ContentView view(List<Article> rows, UUID viewerId, boolean withSpecialty) {
		List<UUID> ids = rows.stream().map(Article::getId).toList();
		List<UUID> authorIds = rows.stream().map(Article::getAuthorId).distinct().toList();
		List<TagRow> tagRows = ids.isEmpty() ? List.of() : articleTags.findTagRows(ids);
		return assembler.load(Revision.ContentType.ARTICLE, Kind.ARTICLE, ids, authorIds, tagRows, viewerId,
				withSpecialty);
	}

	private ArticleSummary toSummary(Article article, ContentView view) {
		UUID id = article.getId();
		Engagement engagement = view.engagement(id);
		return new ArticleSummary(id, article.getTitle(), ContentText.excerpt(article.getBody()),
				view.author(article.getAuthorId()), view.tags(id), view.thumbnailUrl(id), engagement.upvoteCount(),
				engagement.downvoteCount(), article.getScore(), engagement.myVote(), engagement.commentCount(),
				view.edited(id), engagement.bookmarked(), article.getCreatedAt(), article.getUpdatedAt());
	}

}
