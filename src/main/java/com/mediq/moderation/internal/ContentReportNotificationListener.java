package com.mediq.moderation.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends the notifications for reports closed by a content deletion, after the delete transaction committed. A
 * failure here is logged and swallowed: the content stays deleted and its reports stay closed.
 *
 * <p>The write itself runs in {@link ContentReportNotificationWriter} under {@code REQUIRES_NEW}, because in the
 * AFTER_COMMIT phase the original transaction is already finished. The try/catch lives here, outside that
 * transaction, so a failed SQL statement rolls the writer's transaction back cleanly instead of being caught inside
 * a PostgreSQL transaction that is already aborted.
 *
 * <p>TODO(Sprint 3, #13, PH5-BINH-S3): replace the writer with a call to the notification service once it exists.
 */
@Component
class ContentReportNotificationListener {

	private static final Logger log = LoggerFactory.getLogger(ContentReportNotificationListener.class);

	private final ContentReportNotificationWriter writer;

	ContentReportNotificationListener(ContentReportNotificationWriter writer) {
		this.writer = writer;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void onReportsResolved(ContentReportsResolvedEvent event) {
		try {
			writer.write(event);
		}
		catch (RuntimeException ex) {
			// Ids only: no titles, summaries or report reasons (code_conventions, logging).
			log.error("Could not notify about {} reports resolved for {} {}", event.reports().size(),
					event.contentType(), event.contentId(), ex);
		}
	}

}
