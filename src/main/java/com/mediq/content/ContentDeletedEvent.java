package com.mediq.content;

import java.util.UUID;

import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Revision;

/**
 * Published inside the transaction that soft-deletes a question, article or comment. {@code moderation} listens, in the same
 * transaction, to close the open reports and write the audit rows (BR-13, REQ-SOC-003), so a failure there rolls the
 * deletion back. The notifications are not part of it: {@code moderation} sends them after the commit, in a
 * transaction of its own, and a failure there never undoes the deletion. {@code content} cannot call
 * {@code moderation} because it sits above.
 */
public record ContentDeletedEvent(Revision.ContentType contentType, UUID contentId, UUID actorId,
		DeleteReason reason) {

	public static ContentDeletedEvent commentDeletedByAuthor(UUID commentId, UUID authorId) {
		return new ContentDeletedEvent(Revision.ContentType.COMMENT, commentId, authorId, DeleteReason.USER_DELETED);
	}
}
