package com.mediq.notification;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.notification.dto.MarkAllReadResponse;
import com.mediq.notification.dto.MarkReadResponse;
import com.mediq.notification.dto.NotificationItem;
import com.mediq.notification.dto.UnreadCountResponse;

/** In-app delivery and the recipient's personal inbox (FR-09, BR-19). */
public interface NotificationService {

	CursorPaginationResponse<NotificationItem> listNotifications(UUID recipientId, Filter status, CursorQuery query);

	UnreadCountResponse getUnreadCount(UUID recipientId);

	MarkReadResponse markRead(UUID recipientId, UUID notificationId);

	MarkAllReadResponse markAllRead(UUID recipientId);

	/**
	 * Reuse the event id on retries. A new decision on the same report or verification has its own id.
	 * System acknowledgements have a null actor. A recipient's own actions are skipped.
	 */
	void send(UUID recipientId, UUID actorId, UUID eventId, NotificationType type, String title, String summary,
			NotificationRelatedType relatedType, UUID relatedId);

	/** Auto-resolution is delivered as one independent batch after the deletion commits (PR #47). */
	void sendAfterDeletion(ReportsResolvedByDeletion event);

	enum Filter {
		ALL, UNREAD
	}

	enum NotificationType {
		COMMENT_ON_QUESTION,
		COMMENT_ON_ARTICLE,
		@JsonProperty("COMMENT_REPLY")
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

	enum NotificationRelatedType {
		QUESTION,
		ARTICLE,
		COMMENT,
		@JsonProperty("VERIFICATION")
		DOCTOR_VERIFICATION,
		ACCOUNT
	}
}
