package com.mediq.content.internal;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.common.api.ImageInfo;
import com.mediq.content.AuthorSpecialtyLookup;
import com.mediq.content.ContentEngagementLookup;
import com.mediq.content.ContentEngagementLookup.Kind;
import com.mediq.content.ImageRepository;
import com.mediq.content.RevisionRepository;
import com.mediq.content.TagRow;
import com.mediq.content.dto.TagSummary;
import com.mediq.content.entity.Image;
import com.mediq.content.entity.Revision;
import com.mediq.user.AuthorLookup;

import org.springframework.stereotype.Component;

/** Loads the related data of a page of questions or articles and keeps the number of queries constant (NFR-01). */
@Component
class ContentAssembler {

	private final AuthorLookup authorLookup;
	private final ContentEngagementLookup engagementLookup;
	private final AuthorSpecialtyLookup specialtyLookup;
	private final RevisionRepository revisions;
	private final ImageRepository images;
	private final ContentImageSupport imageSupport;

	ContentAssembler(AuthorLookup authorLookup, ContentEngagementLookup engagementLookup,
			AuthorSpecialtyLookup specialtyLookup, RevisionRepository revisions, ImageRepository images,
			ContentImageSupport imageSupport) {
		this.authorLookup = authorLookup;
		this.engagementLookup = engagementLookup;
		this.specialtyLookup = specialtyLookup;
		this.revisions = revisions;
		this.images = images;
		this.imageSupport = imageSupport;
	}

	/**
	 * @param tagRows tags of the given contents, ordered by name
	 * @param withSpecialty whether to look up the authors' specialty (article detail only)
	 */
	ContentView load(Revision.ContentType type, Kind kind, List<UUID> contentIds, Collection<UUID> authorIds,
			List<TagRow> tagRows, UUID viewerId, boolean withSpecialty) {
		if (contentIds.isEmpty()) {
			return new ContentView(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
		}
		Map<UUID, List<TagSummary>> tags = new HashMap<>();
		for (TagRow row : tagRows) {
			tags.computeIfAbsent(row.contentId(), id -> new java.util.ArrayList<>())
				.add(new TagSummary(row.tagId(), row.name()));
		}

		Map<UUID, Revision> latest = revisions.findLatest(type, contentIds)
			.stream()
			.collect(Collectors.toMap(Revision::getContentId, Function.identity()));
		Map<UUID, Integer> revisionCounts = new HashMap<>();
		latest.forEach((id, revision) -> revisionCounts.put(id, revision.getNumber()));

		return new ContentView(authorLookup.findAuthors(authorIds), tags, revisionCounts, attachedImages(latest),
				engagementLookup.engagementOf(kind, contentIds, viewerId),
				withSpecialty ? specialtyLookup.specialtyOf(authorIds) : Map.of());
	}

	/** Images currently attached, in the order of the newest revision; detached or deleted ones are left out. */
	private Map<UUID, List<ImageInfo>> attachedImages(Map<UUID, Revision> latest) {
		Set<UUID> wanted = latest.values()
			.stream()
			.flatMap(revision -> revision.getImageIds().stream())
			.collect(Collectors.toSet());
		if (wanted.isEmpty()) {
			return Map.of();
		}
		Map<UUID, Image> byId = images.findAllByIdInAndStatusIn(wanted, EnumSet.of(Image.Status.CONFIRMED))
			.stream()
			.collect(Collectors.toMap(Image::getId, Function.identity()));
		Map<UUID, List<ImageInfo>> result = new LinkedHashMap<>();
		latest.forEach((contentId, revision) -> result.put(contentId, revision.getImageIds()
			.stream()
			.map(byId::get)
			.filter(java.util.Objects::nonNull)
			.map(imageSupport::toInfo)
			.toList()));
		return result;
	}

}
