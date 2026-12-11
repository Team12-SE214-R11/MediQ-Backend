package com.mediq.moderation.internal;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the {@code notifications} rows for reports closed by a content deletion: no actor (the system acts), and
 * the reported party never learns who reported (NFR-05.7). All rows commit together or none does.
 *
 * <p>TEMPORARY: the {@code notification} module has no service yet, so the rows are written with SQL. Sprint 3
 * (#13, PH5-BINH-S3) moves this to that service. Keep the same {@code event_id}s there, so that
 * {@code uq_notifications_event_id_recipient_id_type} still stops duplicates: {@code reportId} for each reporter and
 * {@code contentId} for the owner.
 */
@Component
class ContentReportNotificationWriter {

	static final String REPORTER_TITLE = "Báo cáo của bạn đã được xử lý";
	static final String REPORTER_SUMMARY = "Nội dung bạn báo cáo đã được chủ sở hữu xoá.";
	static final String OWNER_TITLE = "Báo cáo về nội dung của bạn đã được xử lý";
	static final String OWNER_SUMMARY = "Nội dung của bạn từng bị báo cáo và đã được xoá, nên báo cáo được đóng lại.";

	private final JdbcClient jdbc;

	ContentReportNotificationWriter(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** REQUIRES_NEW: the caller runs in AFTER_COMMIT, where the delete transaction is already over. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	void write(ContentReportsResolvedEvent event) {
		String relatedType = event.contentType().name();
		for (ContentReportsResolvedEvent.ResolvedReport report : event.reports()) {
			insert(report.reporterId(), report.reportId(), "REPORT_RESOLVED", REPORTER_TITLE, REPORTER_SUMMARY,
					relatedType, event.contentId());
		}
		// Exactly one notification for the reported party, however many reports were open (UC-ADM-004).
		insert(event.ownerId(), event.contentId(), "REPORT_AGAINST_YOU_RESOLVED", OWNER_TITLE, OWNER_SUMMARY,
				relatedType, event.contentId());
	}

	/** {@code on conflict do nothing}: a repeated event must not fail the whole batch. */
	private void insert(UUID recipientId, UUID eventId, String type, String title, String summary,
			String relatedType, UUID relatedId) {
		jdbc.sql("""
				insert into notifications (recipient_id, actor_id, event_id, type, title, summary, related_type, related_id)
				values (:recipientId, null, :eventId, :type, :title, :summary, :relatedType, :relatedId)
				on conflict (event_id, recipient_id, type) do nothing
				""")
			.param("recipientId", recipientId)
			.param("eventId", eventId)
			.param("type", type)
			.param("title", title)
			.param("summary", summary)
			.param("relatedType", relatedType)
			.param("relatedId", relatedId)
			.update();
	}

}
