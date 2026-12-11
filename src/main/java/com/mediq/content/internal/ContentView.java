package com.mediq.content.internal;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.ImageInfo;
import com.mediq.content.ContentEngagementLookup.Engagement;
import com.mediq.content.dto.TagSummary;

/** Everything a page of contents needs besides its own rows, loaded in a fixed number of queries. */
final class ContentView {

	private static final AuthorSummary UNKNOWN_AUTHOR = new AuthorSummary(null, "deleted_user", "Deleted MediQ user",
			null, false);

	private final Map<UUID, AuthorSummary> authors;
	private final Map<UUID, List<TagSummary>> tags;
	private final Map<UUID, Integer> revisionCounts;
	private final Map<UUID, List<ImageInfo>> images;
	private final Map<UUID, Engagement> engagement;
	private final Map<UUID, String> specialties;

	ContentView(Map<UUID, AuthorSummary> authors, Map<UUID, List<TagSummary>> tags, Map<UUID, Integer> revisionCounts,
			Map<UUID, List<ImageInfo>> images, Map<UUID, Engagement> engagement, Map<UUID, String> specialties) {
		this.authors = authors;
		this.tags = tags;
		this.revisionCounts = revisionCounts;
		this.images = images;
		this.engagement = engagement;
		this.specialties = specialties;
	}

	AuthorSummary author(UUID authorId) {
		return authors.getOrDefault(authorId, UNKNOWN_AUTHOR);
	}

	List<TagSummary> tags(UUID contentId) {
		return tags.getOrDefault(contentId, List.of());
	}

	/** Revision 1 exists from creation, so the count is never below 1. */
	int revisionCount(UUID contentId) {
		return revisionCounts.getOrDefault(contentId, 1);
	}

	boolean edited(UUID contentId) {
		return revisionCount(contentId) > 1;
	}

	List<ImageInfo> images(UUID contentId) {
		return images.getOrDefault(contentId, List.of());
	}

	String thumbnailUrl(UUID contentId) {
		List<ImageInfo> list = images(contentId);
		return list.isEmpty() ? null : list.get(0).thumbnailUrl();
	}

	Engagement engagement(UUID contentId) {
		return engagement.getOrDefault(contentId, Engagement.NONE);
	}

	String specialty(UUID authorId) {
		return specialties.get(authorId);
	}

}
