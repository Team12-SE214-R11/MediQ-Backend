package com.mediq.content.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ContentModerationService;
import com.mediq.content.ImageRepository;
import com.mediq.content.QuestionRepository;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.ContentStatus;
import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Image;
import com.mediq.content.entity.Question;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link ContentModerationService} backing moderation lookups, confirmed image URLs, and
 * trigger-driven cascade removals.
 */
@Service
public class ContentModerationServiceImpl implements ContentModerationService {

	private final QuestionRepository questionRepository;
	private final ArticleRepository articleRepository;
	private final ImageRepository imageRepository;
	private final StorageAdapter storageAdapter;
	private final Clock clock;

	/** Creates the service with content repositories, storage URL builder, and UTC clock. */
	public ContentModerationServiceImpl(QuestionRepository questionRepository, ArticleRepository articleRepository,
			ImageRepository imageRepository, StorageAdapter storageAdapter, Clock clock) {
		this.questionRepository = questionRepository;
		this.articleRepository = articleRepository;
		this.imageRepository = imageRepository;
		this.storageAdapter = storageAdapter;
		this.clock = clock;
	}

	/** Loads a question or article (including {@code DELETED} rows) for report detail projection. */
	@Override
	@Transactional(readOnly = true)
	public Optional<RootContentView> findRootContent(RootKind kind, UUID id) {
		return switch (kind) {
			case QUESTION -> questionRepository.findById(id).map(ContentModerationServiceImpl::toView);
			case ARTICLE -> articleRepository.findById(id).map(ContentModerationServiceImpl::toView);
		};
	}

	/** Batch-loads root content projections keyed by UUID. */
	@Override
	@Transactional(readOnly = true)
	public Map<UUID, RootContentView> findRootContents(RootKind kind, Collection<UUID> ids) {
		if (ids == null || ids.isEmpty()) {
			return Map.of();
		}
		Map<UUID, RootContentView> result = new LinkedHashMap<>();
		switch (kind) {
			case QUESTION -> questionRepository.findAllById(ids)
				.forEach(question -> result.put(question.getId(), toView(question)));
			case ARTICLE -> articleRepository.findAllById(ids)
				.forEach(article -> result.put(article.getId(), toView(article)));
		}
		return result;
	}

	/**
	 * Marks an {@code ACTIVE} question or article {@code DELETED} with {@code ADMIN_REMOVED} and flushes so
	 * {@code fn_cascade_root_deletion} cascades comments and images in the same transaction.
	 */
	@Override
	@Transactional
	public Instant removeRootContentByAdmin(RootKind kind, UUID id) {
		Instant now = clock.instant();
		switch (kind) {
			case QUESTION -> {
				Question question = questionRepository.findByIdAndDeletedAtIsNull(id)
					.orElseThrow(AppException::notFound);
				question.markDeleted(now, DeleteReason.ADMIN_REMOVED);
				questionRepository.saveAndFlush(question);
				return question.getDeletedAt();
			}
			case ARTICLE -> {
				Article article = articleRepository.findByIdAndDeletedAtIsNull(id)
					.orElseThrow(AppException::notFound);
				article.markDeleted(now, DeleteReason.ADMIN_REMOVED);
				articleRepository.saveAndFlush(article);
				return article.getDeletedAt();
			}
		}
		throw new IllegalStateException("Unsupported kind: " + kind);
	}

	/** Lists {@code CONFIRMED} images attached to an owner using public gateway URLs (NFR-04.12). */
	@Override
	@Transactional(readOnly = true)
	public List<ImageInfo> findConfirmedImages(ImageOwnerType ownerType, UUID ownerId) {
		Image.OwnerType entityOwnerType = Image.OwnerType.valueOf(ownerType.name());
		return imageRepository
			.findByOwnerTypeAndOwnerIdAndStatusOrderByUploadedAtAscIdAsc(entityOwnerType, ownerId,
					Image.Status.CONFIRMED)
			.stream()
			.map(image -> new ImageInfo(image.getId(), storageAdapter.publicUrl(image.getOriginalKey()),
					storageAdapter.publicUrl(image.getDisplayKey()),
					storageAdapter.publicUrl(image.getThumbnailKey())))
			.toList();
	}

	/** Counts active questions for the admin dashboard. */
	@Override
	@Transactional(readOnly = true)
	public long countActiveQuestions() {
		return questionRepository.countByStatusAndDeletedAtIsNull(ContentStatus.ACTIVE);
	}

	/** Counts active articles for the admin dashboard. */
	@Override
	@Transactional(readOnly = true)
	public long countActiveArticles() {
		return articleRepository.countByStatusAndDeletedAtIsNull(ContentStatus.ACTIVE);
	}

	private static RootContentView toView(Question question) {
		boolean active = question.getStatus() == ContentStatus.ACTIVE && question.getDeletedAt() == null;
		return new RootContentView(question.getId(), RootKind.QUESTION, active, question.getTitle(),
				question.getBody(), question.getAuthorId());
	}

	private static RootContentView toView(Article article) {
		boolean active = article.getStatus() == ContentStatus.ACTIVE && article.getDeletedAt() == null;
		return new RootContentView(article.getId(), RootKind.ARTICLE, active, article.getTitle(),
				article.getBody(), article.getAuthorId());
	}

}
