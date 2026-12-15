package com.mediq.notification.internal;

import com.mediq.notification.CommentCreatedEvent;
import com.mediq.notification.NotificationService;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.notification.ReportChangedEvent;
import com.mediq.notification.ReportsResolvedByDeletion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Only the deletion batch runs after commit. All other notifications share the publishing transaction. */
@Component
public class NotificationEventListener {

	private static final Logger log = LoggerFactory.getLogger(NotificationEventListener.class);

	private final NotificationService notifications;

	NotificationEventListener(NotificationService notifications) {
		this.notifications = notifications;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void onReportsResolvedByDeletion(ReportsResolvedByDeletion event) {
		try {
			notifications.sendAfterDeletion(event);
		}
		catch (RuntimeException ex) {
			// The exception may contain the failed SQL row. Log only the target id (NFR-05.7).
			log.error("Could not deliver report notifications for deleted target {}", event.targetId());
		}
	}

	@EventListener
	void onCommentCreated(CommentCreatedEvent event) {
		// Store only the actor id. Copying a display name would defeat anonymisation after deletion (BR-27).
		switch (event.targetType()) {
			case QUESTION -> notifications.send(event.recipientId(), event.actorId(), event.commentId(),
					NotificationType.COMMENT_ON_QUESTION, "Bình luận mới", "Có bình luận mới trên câu hỏi của bạn.",
					event.targetType(), event.targetId());
			case ARTICLE -> notifications.send(event.recipientId(), event.actorId(), event.commentId(),
					NotificationType.COMMENT_ON_ARTICLE, "Bình luận mới", "Có bình luận mới trên bài viết của bạn.",
					event.targetType(), event.targetId());
			case COMMENT -> notifications.send(event.recipientId(), event.actorId(), event.commentId(),
					NotificationType.REPLY_TO_COMMENT, "Phản hồi mới", "Có người đã trả lời bình luận của bạn.",
					event.targetType(), event.targetId());
			default -> throw new IllegalArgumentException("Invalid comment target");
		}
	}

	@EventListener
	void onReportChanged(ReportChangedEvent event) {
		switch (event.change()) {
			case CREATED -> notifications.send(event.reporterId(), null, event.eventId(), NotificationType.REPORT_CREATED,
					"Đã tiếp nhận báo cáo", "Báo cáo của bạn đang chờ xem xét.", event.targetType(), event.targetId());
			case REJECTED -> notifications.send(event.reporterId(), event.actorId(), event.eventId(),
					NotificationType.REPORT_REJECTED, "Báo cáo bị từ chối", "Báo cáo của bạn đã bị từ chối.",
					event.targetType(), event.targetId());
			case REOPENED -> notifications.send(event.reporterId(), event.actorId(), event.eventId(),
					NotificationType.REPORT_REOPENED, "Báo cáo được mở lại", "Báo cáo của bạn đang được xem xét lại.",
					event.targetType(), event.targetId());
			case RESOLVED -> {
				notifications.send(event.reporterId(), event.actorId(), event.eventId(), NotificationType.REPORT_RESOLVED,
						"Báo cáo đã được xử lý", "Báo cáo của bạn đã được xử lý.", event.targetType(), event.targetId());
				if (event.ownerId() != null) {
					notifications.send(event.ownerId(), event.actorId(), event.eventId(),
							NotificationType.REPORT_AGAINST_YOU_RESOLVED, "Kết quả xử lý báo cáo",
							"Báo cáo liên quan đến nội dung hoặc tài khoản của bạn đã được xử lý.",
							event.targetType(), event.targetId());
				}
			}
		}
	}
}
