package com.mediq.content;

/**
 * Thrown by {@link TagService} when creating a tag whose name collides case-insensitively with an active tag.
 */
public class TagAlreadyExistsException extends RuntimeException {

	/** Creates an exception for the conflicting tag name. */
	public TagAlreadyExistsException(String name) {
		super("Active tag already exists: " + name);
	}

}
