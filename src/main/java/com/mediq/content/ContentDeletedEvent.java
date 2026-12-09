package com.mediq.content;

import java.util.UUID;

import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Revision;

/**
 * Published inside the transaction that soft-deletes a question or article. {@code moderation} listens, in the same
 * transaction, to resolve open reports and notify reporters (BR-13, REQ-SOC-003); {@code content} cannot call it
 * because it sits above.
 */
public record ContentDeletedEvent(Revision.ContentType contentType, UUID contentId, UUID actorId,
		DeleteReason reason) {
}
