package com.mediq.notification.internal;

import java.util.ArrayList;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.Cursor;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.notification.NotificationService;
import com.mediq.notification.ReportsResolvedByDeletion;
import com.mediq.notification.dto.MarkAllReadResponse;
import com.mediq.notification.dto.MarkReadResponse;
import com.mediq.notification.dto.NotificationItem;
import com.mediq.notification.dto.UnreadCountResponse;
import com.mediq.notification.entity.Notification.Status;
import com.mediq.notification.internal.NotificationInboxRepository.Entry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class NotificationServiceImpl implements NotificationService {

	private static final Logger log = LoggerFactory.getLogger(NotificationServiceImpl.class);

	private final NotificationWriteRepository notifications;
	private final TransactionTemplate deliveryTransaction;
	private final NotificationInboxRepository inbox;

	NotificationServiceImpl(NotificationWriteRepository notifications, NotificationInboxRepository inbox,
			PlatformTransactionManager transactionManager) {
		this.deliveryTransaction = new TransactionTemplate(transactionManager);
		this.deliveryTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.notifications = notifications;
		this.inbox = inbox;
	}

	@Override
	@Transactional(readOnly = true)
	public CursorPaginationResponse<NotificationItem> listNotifications(UUID recipientId, Filter status, CursorQuery query) {
		var entries = inbox.page(recipientId, status, query.after(), query.fetchSize());
		return CursorPaginationResponse.of(entries, query, NotificationServiceImpl::toItem,
				entry -> new Cursor(entry.createdAt(), entry.id()));
	}

	// Resolve the current display name (including the anonymised name after deletion) only for social events.
	private static NotificationItem toItem(Entry entry) {
		String summary = entry.summary();
		if (entry.actorName() != null) {
			summary = switch (entry.type()) {
				case COMMENT_ON_QUESTION -> entry.actorName() + " đã bình luận trên câu hỏi của bạn.";
				case COMMENT_ON_ARTICLE -> entry.actorName() + " đã bình luận trên bài viết của bạn.";
				case REPLY_TO_COMMENT -> entry.actorName() + " đã trả lời bình luận của bạn.";
				default -> entry.summary();
			};
		}
		return new NotificationItem(entry.id(), entry.type(), entry.title(), summary, entry.status(), entry.target(),
				entry.createdAt(), entry.readAt());
	}

	@Override
	// A single indexed SELECT is atomic. Polling only needs to join a transaction if its caller has one.
	@Transactional(readOnly = true, propagation = Propagation.SUPPORTS)
	public UnreadCountResponse getUnreadCount(UUID recipientId) {
		return new UnreadCountResponse(inbox.countUnread(recipientId));
	}

	@Override
	@Transactional
	public MarkReadResponse markRead(UUID recipientId, UUID notificationId) {
		// A separate SELECT sees the first timestamp even if a concurrent read won the UPDATE (READ COMMITTED).
		var readAt = inbox.markRead(recipientId, notificationId)
			.or(() -> inbox.findReadAt(recipientId, notificationId))
			.orElseThrow(AppException::notFound);
		return new MarkReadResponse(notificationId, Status.READ, readAt);
	}

	@Override
	@Transactional
	public MarkAllReadResponse markAllRead(UUID recipientId) {
		return inbox.markAllRead(recipientId);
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
	public void sendAfterDeletion(ReportsResolvedByDeletion event) {
		record Delivery(UUID recipientId, UUID eventId, NotificationType type, String title, String summary) {
		}

		boolean account = event.targetType() == NotificationRelatedType.ACCOUNT;
		String reporterSummary = switch (event.cause()) {
			case OWNER_DELETED -> account ? "Tài khoản bạn báo cáo đã được xoá."
					: "Nội dung bạn báo cáo đã được chủ sở hữu xoá.";
			case ADMIN_REMOVED -> "Nội dung bạn báo cáo đã được quản trị viên gỡ.";
		};
		var deliveries = new ArrayList<Delivery>();
		for (var report : event.reports()) {
			deliveries.add(new Delivery(report.reporterId(), report.reportId(), NotificationType.REPORT_RESOLVED,
					"Báo cáo của bạn đã được xử lý", reporterSummary));
		}
		// UC-ADM-004: only one notice for the owner, even when several reporters are involved.
		if (!account && event.ownerId() != null && !event.reports().isEmpty()) {
			String ownerSummary = switch (event.cause()) {
				case OWNER_DELETED -> "Nội dung của bạn từng bị báo cáo và đã được xoá, nên báo cáo được đóng lại.";
				case ADMIN_REMOVED -> "Quản trị viên đã gỡ nội dung của bạn và đóng báo cáo liên quan.";
			};
			deliveries.add(new Delivery(event.ownerId(), event.targetId(), NotificationType.REPORT_AGAINST_YOU_RESOLVED,
					"Báo cáo về nội dung của bạn đã được xử lý", ownerSummary));
		}
		for (var delivery : deliveries) {
			if (delivery.recipientId().equals(event.removingAdminId())) {
				continue;
			}
			try {
				deliveryTransaction.executeWithoutResult(tx ->
					send(delivery.recipientId(), null, delivery.eventId(), delivery.type(), delivery.title(),
							delivery.summary(), event.targetType(), event.targetId()));
			}
			catch (RuntimeException ex) {
				// SQL exceptions can contain private row data. Record only the target identifier.
				log.error("Could not deliver report notification for deleted target {}", event.targetId());
			}
		}
	}
}
