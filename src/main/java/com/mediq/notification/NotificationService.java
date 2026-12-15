package com.mediq.notification;

import java.util.UUID;

/**
 * Public service contract of the {@code notification} module for persisting in-app notifications inside the active
 * business transaction (FR-09).
 */
public interface NotificationService {

	/**
	 * Persists a notification for {@code recipientId}. When {@code actorId} equals {@code recipientId}, {@code actorId}
	 * is stored as {@code null} to satisfy {@code chk_notifications_recipient}.
	 */
	void send(UUID recipientId, UUID actorId, UUID eventId, NotificationType type, String title, String summary,
			NotificationRelatedType relatedType, UUID relatedId);

	/** Notification type matching {@code chk_notifications_type} without exposing the JPA entity. */
	enum NotificationType {
		COMMENT_ON_QUESTION,
		COMMENT_ON_ARTICLE,
		REPLY_TO_COMMENT,
		VERIFICATION_APPROVED,
		VERIFICATION_REJECTED,
		VERIFICATION_REVOKED,
		REPORT_CREATED,
		REPORT_RESOLVED,
		REPORT_REJECTED,
		REPORT_REOPENED,
		REPORT_AGAINST_YOU_RESOLVED
	}

	/** Related target type matching {@code chk_notifications_related_type} without exposing the JPA entity. */
	enum NotificationRelatedType {
		QUESTION,
		ARTICLE,
		COMMENT,
		DOCTOR_VERIFICATION,
		ACCOUNT
	}

}
