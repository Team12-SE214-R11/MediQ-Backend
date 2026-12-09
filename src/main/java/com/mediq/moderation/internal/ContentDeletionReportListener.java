package com.mediq.moderation.internal;

import java.util.List;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.entity.DeleteReason;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Closes the open reports against a question or article its author deletes, and tells the people involved
 * (REQ-SOC-003, REQ-SOC-007, FR-08, FR-09, STD-02, STD-06). It runs in the delete transaction, so the reports, the
 * notifications and the audit rows commit or roll back together with the deletion.
 *
 * <p>The notifications are written with SQL because the {@code notification} module has no service yet; the rows
 * follow the contract of {@code notifications}: no actor (the system acts), and the reported party never learns who
 * reported (NFR-05.7).
 */
@Component
class ContentDeletionReportListener {

	static final String RESOLUTION_NOTE = "Nội dung đã bị chủ sở hữu xoá";
	static final String REPORTER_TITLE = "Báo cáo của bạn đã được xử lý";
	static final String REPORTER_SUMMARY = "Nội dung bạn báo cáo đã được chủ sở hữu xoá.";
	static final String OWNER_TITLE = "Báo cáo về nội dung của bạn đã được xử lý";
	static final String OWNER_SUMMARY = "Nội dung của bạn từng bị báo cáo và đã được xoá, nên báo cáo được đóng lại.";

	private final JdbcClient jdbc;
	private final AuditLogService auditLog;

	ContentDeletionReportListener(JdbcClient jdbc, AuditLogService auditLog) {
		this.jdbc = jdbc;
		this.auditLog = auditLog;
	}

	@EventListener
	void onContentDeleted(ContentDeletedEvent event) {
		// An Admin removal has its own use case (API-ADM-09) with its own notifications.
		if (event.reason() != DeleteReason.USER_DELETED) {
			return;
		}
		String targetType = event.contentType().name();
		List<UUID[]> resolved = jdbc.sql("""
				update reports
				set status = 'RESOLVED', reviewed_at = now(), resolution_note = :note
				where target_type = :targetType and target_id = :targetId and status in ('PENDING', 'REVIEWING')
				returning id, reporter_id
				""")
			.param("note", RESOLUTION_NOTE)
			.param("targetType", targetType)
			.param("targetId", event.contentId())
			.query((rs, rowNum) -> new UUID[] { rs.getObject("id", UUID.class), rs.getObject("reporter_id", UUID.class) })
			.list();
		if (resolved.isEmpty()) {
			return;
		}

		for (UUID[] report : resolved) {
			notify(report[1], report[0], "REPORT_RESOLVED", REPORTER_TITLE, REPORTER_SUMMARY, targetType,
					event.contentId());
			auditLog.record(null, "REPORT_RESOLVED", "REPORT", report[0]);
		}
		// Exactly one notification for the reported party, however many reports were open (UC-ADM-004).
		notify(event.actorId(), event.contentId(), "REPORT_AGAINST_YOU_RESOLVED", OWNER_TITLE, OWNER_SUMMARY,
				targetType, event.contentId());
	}

	/** {@code eventId} makes the row idempotent through {@code uq_notifications_event_id_recipient_id_type}. */
	private void notify(UUID recipientId, UUID eventId, String type, String title, String summary,
			String relatedType, UUID relatedId) {
		jdbc.sql("""
				insert into notifications (recipient_id, actor_id, event_id, type, title, summary, related_type, related_id)
				values (:recipientId, null, :eventId, :type, :title, :summary, :relatedType, :relatedId)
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
