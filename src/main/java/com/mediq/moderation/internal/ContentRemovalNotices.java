package com.mediq.moderation.internal;

import java.util.List;
import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;

/** Notifications queued by an Admin content removal and delivered only after it commits. */
record ContentRemovalNotices(List<Notice> notices) {

	ContentRemovalNotices {
		notices = List.copyOf(notices);
	}

	record Notice(UUID recipientId, UUID eventId, NotificationType type, String title, String summary,
			NotificationRelatedType relatedType, UUID relatedId) {
	}

}
