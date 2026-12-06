package com.mediq.notification.internal;

import java.util.Objects;
import java.util.UUID;

import com.mediq.notification.NotificationRepository;
import com.mediq.notification.NotificationService;
import com.mediq.notification.entity.Notification;
import com.mediq.notification.entity.Notification.RelatedType;
import com.mediq.notification.entity.Notification.Type;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link NotificationService} persisting {@code UNREAD} notifications within the caller's
 * transaction.
 */
@Service
public class NotificationServiceImpl implements NotificationService {

	private final NotificationRepository notificationRepository;

	/** Creates the service backed by {@link NotificationRepository}. */
	public NotificationServiceImpl(NotificationRepository notificationRepository) {
		this.notificationRepository = notificationRepository;
	}

	/** Persists a new {@code UNREAD} notification row. */
	@Override
	@Transactional
	public void send(UUID recipientId, UUID actorId, UUID eventId, Type type, String title, String summary,
			RelatedType relatedType, UUID relatedId) {
		Objects.requireNonNull(recipientId, "recipientId");
		Objects.requireNonNull(eventId, "eventId");
		Objects.requireNonNull(type, "type");
		UUID effectiveActorId = recipientId.equals(actorId) ? null : actorId;
		Notification notification = new Notification(recipientId, effectiveActorId, eventId, type, title, summary,
				relatedType, relatedId);
		notificationRepository.save(notification);
	}

}
