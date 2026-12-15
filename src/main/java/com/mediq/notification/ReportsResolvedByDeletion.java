package com.mediq.notification;

import java.util.List;
import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;

/** Snapshot of open reports automatically closed when the target's owner deletes it. */
public record ReportsResolvedByDeletion(NotificationRelatedType targetType, UUID targetId, UUID ownerId,
		List<ResolvedReport> reports) {

	public ReportsResolvedByDeletion {
		reports = List.copyOf(reports);
	}

	public record ResolvedReport(UUID reportId, UUID reporterId) {
	}
}
