package com.mediq.notification;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;

/** Snapshot of reports resolved by the removal of one target. */
public record ReportsResolvedByDeletion(NotificationRelatedType targetType, UUID targetId, UUID ownerId,
		List<ResolvedReport> reports, Cause cause) {

	public ReportsResolvedByDeletion {
		reports = List.copyOf(reports);
		Objects.requireNonNull(cause, "cause");
	}

	/** An author deleted their own content or account. */
	public ReportsResolvedByDeletion(NotificationRelatedType targetType, UUID targetId, UUID ownerId,
			List<ResolvedReport> reports) {
		this(targetType, targetId, ownerId, reports, Cause.OWNER_DELETED);
	}

	/** Publish one event per removed target, including comments removed by the same cascade. */
	public static ReportsResolvedByDeletion adminRemoved(NotificationRelatedType targetType, UUID targetId,
			UUID ownerId, List<ResolvedReport> reports) {
		return new ReportsResolvedByDeletion(targetType, targetId, ownerId, reports, Cause.ADMIN_REMOVED);
	}

	public enum Cause {
		OWNER_DELETED, ADMIN_REMOVED
	}

	public record ResolvedReport(UUID reportId, UUID reporterId) {
	}
}
