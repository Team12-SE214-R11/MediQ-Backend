package com.mediq.content;

import java.util.UUID;

/** Lets {@code content} list the revisions of a comment, which belongs to the {@code social} module. */
public interface RevisionTargetLookup {

	/** Whether the comment exists and is not deleted (its root is then active too, BR-15). */
	boolean isActiveComment(UUID commentId);

}
