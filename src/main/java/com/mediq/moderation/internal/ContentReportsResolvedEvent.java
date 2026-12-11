package com.mediq.moderation.internal;

import java.util.List;
import java.util.UUID;

import com.mediq.content.entity.Revision;

/**
 * Published, inside the delete transaction, after the open reports against a question, article or comment were
 * closed. {@link ContentReportNotificationListener} reacts to it only after that transaction commits, so a failed
 * notification can never undo the deletion.
 *
 * @param ownerId the author of the content, told once however many reports were open
 * @param reports the closed reports, with the reporter to tell for each
 */
record ContentReportsResolvedEvent(Revision.ContentType contentType, UUID contentId, UUID ownerId,
		List<ResolvedReport> reports) {

	record ResolvedReport(UUID reportId, UUID reporterId) {
	}

}
