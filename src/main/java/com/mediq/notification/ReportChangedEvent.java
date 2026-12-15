package com.mediq.notification;

import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;

/**
 * Use the report id for creation and a stable id per admin transition for retries. Only a resolution
 * needs the target owner's id. Report reasons and internal review notes never enter the event.
 */
public record ReportChangedEvent(Change change, UUID eventId, UUID actorId, UUID reporterId, UUID ownerId,
		NotificationRelatedType targetType, UUID targetId) {

	public enum Change {
		CREATED, RESOLVED, REJECTED, REOPENED
	}
}
