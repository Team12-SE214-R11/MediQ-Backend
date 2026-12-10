package com.mediq.moderation.internal;

import java.util.List;
import java.util.UUID;

import com.mediq.moderation.ReportRepository;
import com.mediq.notification.NotificationDelivery;
import com.mediq.social.CommentDeletionParticipant;

import org.springframework.stereotype.Component;

@Component
class ModerationCommentDeletionParticipant implements CommentDeletionParticipant {
	private final ReportRepository reports;
	private final NotificationDelivery notifications;

	ModerationCommentDeletionParticipant(ReportRepository reports, NotificationDelivery notifications) {
		this.reports = reports;
		this.notifications = notifications;
	}

	@Override
	public List<UUID> notificationRecipients(UUID commentId) {
		return reports.findOpenCommentReporters(commentId);
	}

	@Override
	public void onCommentDeleted(UUID commentId, UUID authorId) {
		for (var report : reports.resolveOpenAgainstComment(commentId, "Bình luận đã bị tác giả xoá")) {
			notifications.commentReportResolved(report.getId(), report.getReporterId(), authorId, commentId);
		}
	}
}
