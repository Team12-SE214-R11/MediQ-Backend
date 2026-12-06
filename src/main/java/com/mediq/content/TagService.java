package com.mediq.content;

import java.util.UUID;

/**
 * Public service contract of the {@code content} module for managing specialty tags (API-ADM-14..15, BR-17).
 */
public interface TagService {

	/**
	 * Creates a new active specialty tag after enforcing case-insensitive uniqueness among non-deleted tags.
	 *
	 * @throws TagAlreadyExistsException when an active tag with the same name already exists
	 */
	TagView createTag(String name);

	/**
	 * Soft-deletes an active tag so it can no longer be selected while existing content retains its link.
	 */
	void deleteTag(UUID tagId);

	/** Minimal tag projection exposed across module boundaries. */
	record TagView(UUID id, String name) {
	}

}
