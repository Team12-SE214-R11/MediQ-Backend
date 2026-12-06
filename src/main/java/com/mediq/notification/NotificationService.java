package com.mediq.notification;

import java.util.UUID;

import com.mediq.notification.entity.Notification.RelatedType;
import com.mediq.notification.entity.Notification.Type;

/**
 * Public service contract of the {@code notification} module for persisting in-app notifications inside the active
 * business transaction (FR-09).
 */
public interface NotificationService {

	/**
	 * Persists a notification for {@code recipientId}. When {@code actorId} equals {@code recipientId}, {@code actorId}
	 * is stored as {@code null} to satisfy {@code chk_notifications_recipient}.
	 */
	void send(UUID recipientId, UUID actorId, UUID eventId, Type type, String title, String summary,
			RelatedType relatedType, UUID relatedId);

}
