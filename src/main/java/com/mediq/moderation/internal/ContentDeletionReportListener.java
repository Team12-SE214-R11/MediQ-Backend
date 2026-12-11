package com.mediq.moderation.internal;

import java.time.Instant;
import java.util.List;

import com.mediq.audit.AuditLogService;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.entity.DeleteReason;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.entity.Report;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Closes the open reports against a question or article its author deletes (REQ-SOC-003, REQ-SOC-007, FR-08, FR-09,
 * STD-02, STD-06). It runs inside the delete transaction, so closing the reports and the audit rows commit or roll
 * back together with the deletion: if either fails, the content is not deleted.
 *
 * <p>Telling the people involved is not part of that transaction. This listener only publishes a
 * {@link ContentReportsResolvedEvent}; {@link ContentReportNotificationListener} sends the notifications after the
 * commit, in a transaction of its own (decision of the moderation owner on PR #47).
 */
@Component
class ContentDeletionReportListener {

	static final String RESOLUTION_NOTE = "Nội dung đã bị chủ sở hữu xoá";

	private final ReportRepository reports;
	private final AuditLogService auditLog;
	private final ApplicationEventPublisher events;

	ContentDeletionReportListener(ReportRepository reports, AuditLogService auditLog,
			ApplicationEventPublisher events) {
		this.reports = reports;
		this.auditLog = auditLog;
		this.events = events;
	}

	@EventListener
	void onContentDeleted(ContentDeletedEvent event) {
		// An Admin removal has its own use case (API-ADM-09) with its own notifications.
		if (event.reason() != DeleteReason.USER_DELETED) {
			return;
		}
		Report.TargetType targetType = Report.TargetType.valueOf(event.contentType().name());
		List<Report> open = reports.lockOpenAgainstContent(targetType, event.contentId());
		if (open.isEmpty()) {
			return;
		}

		reports.resolveOpenAgainstContent(targetType, event.contentId(), RESOLUTION_NOTE, Instant.now());
		for (Report report : open) {
			auditLog.record(null, "REPORT_RESOLVED", "REPORT", report.getId());
		}
		events.publishEvent(new ContentReportsResolvedEvent(event.contentType(), event.contentId(), event.actorId(),
				open.stream()
					.map(report -> new ContentReportsResolvedEvent.ResolvedReport(report.getId(),
							report.getReporterId()))
					.toList()));
	}

}
