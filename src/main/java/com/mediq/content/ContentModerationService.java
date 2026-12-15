package com.mediq.content;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.ImageInfo;

/**
 * Public service contract of the {@code content} module consumed by {@code moderation} for inspecting reported
 * questions/articles, reading attached confirmed images, and executing admin cascade removals.
 */
public interface ContentModerationService {

	/** Loads a question or article (including soft-deleted rows) for report target rendering. */
	Optional<RootContentView> findRootContent(RootKind kind, UUID id);

	/** Batch-loads root content summaries keyed by ID for report queue excerpts and filtering. */
	Map<UUID, RootContentView> findRootContents(RootKind kind, Collection<UUID> ids);

	/**
	 * Soft-deletes an {@code ACTIVE} question or article with {@code ADMIN_REMOVED}, triggering PostgreSQL cascade
	 * deletion of descendant comments and attached images. Throws 404 {@code NOT_FOUND} if absent or already deleted.
	 */
	Instant removeRootContentByAdmin(RootKind kind, UUID id);

	/** Lists {@code CONFIRMED} images attached to an owner, ordered oldest-first, with public URLs. */
	List<ImageInfo> findConfirmedImages(ImageOwnerType ownerType, UUID ownerId);

	/** Counts active questions for the admin dashboard (API-ADM-16). */
	long countActiveQuestions();

	/** Counts active articles for the admin dashboard (API-ADM-16). */
	long countActiveArticles();

	/** Discriminator for root content tables. */
	enum RootKind {
		QUESTION,
		ARTICLE
	}

	/** Discriminator for image owner types without exposing {@code content} entities. */
	enum ImageOwnerType {
		QUESTION,
		ARTICLE,
		COMMENT
	}

	/** Projection of a question or article without exposing JPA entities across module boundaries. */
	record RootContentView(UUID id, RootKind kind, boolean active, String title, String body, UUID authorId) {
	}

}
