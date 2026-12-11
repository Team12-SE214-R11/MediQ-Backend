package com.mediq.content.internal;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ImageRepository;
import com.mediq.content.QuestionRepository;
import com.mediq.content.RevisionRepository;
import com.mediq.content.RevisionService;
import com.mediq.content.RevisionTargetLookup;
import com.mediq.content.dto.RevisionItem;
import com.mediq.content.entity.Image;
import com.mediq.content.entity.Revision;
import com.mediq.user.AuthorLookup;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RevisionServiceImpl implements RevisionService {

	private static final AuthorSummary UNKNOWN_EDITOR = new AuthorSummary(null, "deleted_user", "Deleted MediQ user",
			null, false);

	private final RevisionRepository revisions;
	private final QuestionRepository questions;
	private final ArticleRepository articles;
	private final RevisionTargetLookup commentLookup;
	private final ImageRepository images;
	private final ContentImageSupport imageSupport;
	private final AuthorLookup authorLookup;

	public RevisionServiceImpl(RevisionRepository revisions, QuestionRepository questions, ArticleRepository articles,
			RevisionTargetLookup commentLookup, ImageRepository images, ContentImageSupport imageSupport,
			AuthorLookup authorLookup) {
		this.revisions = revisions;
		this.questions = questions;
		this.articles = articles;
		this.commentLookup = commentLookup;
		this.images = images;
		this.imageSupport = imageSupport;
		this.authorLookup = authorLookup;
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<RevisionItem> list(Revision.ContentType targetType, UUID targetId, PageQuery query) {
		boolean active = switch (targetType) {
			case QUESTION -> questions.findByIdAndDeletedAtIsNull(targetId).isPresent();
			case ARTICLE -> articles.findByIdAndDeletedAtIsNull(targetId).isPresent();
			case COMMENT -> commentLookup.isActiveComment(targetId);
		};
		if (!active) {
			throw AppException.notFound();
		}

		Page<Revision> page = revisions.findByContentTypeAndContentId(targetType, targetId,
				query.toPageable(Sort.by(Sort.Direction.DESC, "number")));

		Set<UUID> editorIds = page.getContent().stream().map(Revision::getEditorId).collect(Collectors.toSet());
		Map<UUID, AuthorSummary> editors = authorLookup.findAuthors(editorIds);
		Set<UUID> imageIds = page.getContent()
			.stream()
			.flatMap(revision -> revision.getImageIds().stream())
			.collect(Collectors.toSet());
		// Detached images are part of the history (BR-21); deleted ones are gone with their content.
		Map<UUID, Image> imagesById = imageIds.isEmpty() ? Map.of()
				: images.findAllByIdInAndStatusIn(imageIds, EnumSet.of(Image.Status.CONFIRMED, Image.Status.DETACHED))
					.stream()
					.collect(Collectors.toMap(Image::getId, Function.identity()));

		return PaginationResponse.from(page, revision -> {
			List<ImageInfo> infos = revision.getImageIds()
				.stream()
				.map(imagesById::get)
				.filter(java.util.Objects::nonNull)
				.map(imageSupport::toInfo)
				.toList();
			return new RevisionItem(revision.getId(), revision.getNumber(), revision.getContentType(),
					revision.getContentId(), revision.getTitleSnapshot(), revision.getBodySnapshot(), infos,
					editors.getOrDefault(revision.getEditorId(), UNKNOWN_EDITOR), revision.getCreatedAt());
		});
	}

}
