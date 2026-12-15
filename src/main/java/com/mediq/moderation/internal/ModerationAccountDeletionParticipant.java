package com.mediq.moderation.internal;

import java.time.Instant;
import java.util.UUID;

import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.entity.Report;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.ReportsResolvedByDeletion;
import com.mediq.user.AccountDeletionParticipant;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Resolves the open reports against an account when its owner deletes it (UC-USR-004 step 6, FR-14, BR-27). Reports
 * stay in the table; they only change from PENDING or REVIEWING to RESOLVED with a fixed note.
 */
@Component
class ModerationAccountDeletionParticipant implements AccountDeletionParticipant {

	static final String RESOLUTION_NOTE = "Account đã bị xoá";

	private final ReportRepository reportRepository;
	private final ApplicationEventPublisher events;

	ModerationAccountDeletionParticipant(ReportRepository reportRepository, ApplicationEventPublisher events) {
		this.reportRepository = reportRepository;
		this.events = events;
	}

	@Override
	public void onAccountDeleting(UUID accountId, Instant now) {
		var open = reportRepository.lockOpenAgainstTarget(Report.TargetType.ACCOUNT, accountId);
		if (open.isEmpty()) {
			return;
		}
		reportRepository.resolveOpenAgainstAccount(accountId, RESOLUTION_NOTE, now);
		events.publishEvent(new ReportsResolvedByDeletion(NotificationRelatedType.ACCOUNT, accountId, accountId,
				open.stream()
					.map(report -> new ReportsResolvedByDeletion.ResolvedReport(report.getId(), report.getReporterId()))
					.toList()));
	}

}
