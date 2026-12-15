package com.mediq.notification.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;

import com.mediq.notification.NotificationService;
import com.mediq.notification.ReportsResolvedByDeletion;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationServiceImpl implements NotificationService {

	private final NotificationWriteRepository notifications;

	NotificationServiceImpl(NotificationWriteRepository notifications) {
		this.notifications = notifications;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void send(UUID recipientId, UUID actorId, UUID eventId, NotificationType type, String title, String summary,
			NotificationRelatedType relatedType, UUID relatedId) {
		if (recipientId.equals(actorId)) {
			return;
		}
		// Never link the reported party to the reporter (NFR-05.7).
		UUID visibleActor = type == NotificationType.REPORT_AGAINST_YOU_RESOLVED ? null : actorId;
		notifications.insertIfDeliverable(recipientId, visibleActor, eventId, type, title, summary, relatedType, relatedId);
	}

	@Override
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void sendAfterDeletion(ReportsResolvedByDeletion event) {
		record Delivery(UUID recipientId, UUID eventId, NotificationType type, String title, String summary) {
		}

		boolean account = event.targetType() == NotificationRelatedType.ACCOUNT;
		var deliveries = new ArrayList<Delivery>();
		for (var report : event.reports()) {
			deliveries.add(new Delivery(report.reporterId(), report.reportId(), NotificationType.REPORT_RESOLVED,
					"Báo cáo của bạn đã được xử lý", account ? "Tài khoản bạn báo cáo đã được xoá."
							: "Nội dung bạn báo cáo đã được chủ sở hữu xoá."));
		}
		// UC-ADM-004: only one notice for the owner, even when several reporters are involved.
		if (!account && !event.reports().isEmpty()) {
			deliveries.add(new Delivery(event.ownerId(), event.targetId(), NotificationType.REPORT_AGAINST_YOU_RESOLVED,
					"Báo cáo về nội dung của bạn đã được xử lý",
					"Nội dung của bạn từng bị báo cáo và đã được xoá, nên báo cáo được đóng lại."));
		}
		// Each insert locks its recipient. Use PostgreSQL's unsigned UUID order across concurrent batches.
		deliveries.sort(Comparator.comparing(delivery -> delivery.recipientId().toString()));
		for (var delivery : deliveries) {
			send(delivery.recipientId(), null, delivery.eventId(), delivery.type(), delivery.title(),
					delivery.summary(), event.targetType(), event.targetId());
		}
	}
}
