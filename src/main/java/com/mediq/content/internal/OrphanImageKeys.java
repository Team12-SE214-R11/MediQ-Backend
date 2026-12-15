package com.mediq.content.internal;

import java.util.List;
import java.util.Set;

import com.mediq.content.ImageRepository.OrphanedImageProjection;

/** Verify all three stored keys belong to this content image before removing the first object. */
final class OrphanImageKeys {

	private static final Set<String> EXTENSIONS = Set.of("jpg", "jpeg", "png", "gif", "webp");

	private OrphanImageKeys() {
	}

	static List<String> forDeletion(OrphanedImageProjection image) {
		String prefix = "content/" + image.getId() + "/";
		return List.of(variant(prefix + "original.", image.getOriginalKey()),
				variant(prefix + "display.", image.getDisplayKey()),
				variant(prefix + "thumbnail.", image.getThumbnailKey()));
	}

	private static String variant(String expectedPrefix, String key) {
		if (key == null || !key.startsWith(expectedPrefix) || !EXTENSIONS.contains(key.substring(expectedPrefix.length()))) {
			throw new IllegalArgumentException("Invalid content image variant key");
		}
		return key;
	}
}
