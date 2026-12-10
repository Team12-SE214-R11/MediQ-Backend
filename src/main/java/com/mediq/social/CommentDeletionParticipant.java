package com.mediq.social;

import java.util.List;
import java.util.UUID;

/** Invoked after the selected Comment is soft-deleted, within the same transaction. */
public interface CommentDeletionParticipant {
	List<UUID> notificationRecipients(UUID commentId);

	void onCommentDeleted(UUID commentId, UUID authorId);
}
