package com.mediq.notification;

import java.util.Objects;
import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;

/**
 * The report ID identifies creation and terminal resolution. For rejection and reopening, pass the ID
 * of the audit row already written for that transition. Replaying a decision reuses that row.
 * Only resolution needs the target owner's ID.
 */
public record ReportChangedEvent(Change change, UUID reportId, UUID transitionAuditId, UUID actorId, UUID reporterId,
		UUID ownerId, NotificationRelatedType targetType, UUID targetId) {

	public ReportChangedEvent {
		Objects.requireNonNull(change, "change");
		Objects.requireNonNull(reportId, "reportId");
		if (change == Change.REJECTED || change == Change.REOPENED) {
			Objects.requireNonNull(transitionAuditId, "transitionAuditId");
		}
	}

	public UUID eventId() {
		return switch (change) {
			case CREATED, RESOLVED -> reportId;
			case REJECTED, REOPENED -> transitionAuditId;
		};
	}

	public enum Change {
		CREATED, RESOLVED, REJECTED, REOPENED
	}
}
