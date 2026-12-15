package com.mediq.notification;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;

/** Snapshot of reports resolved by the removal of one target. */
public record ReportsResolvedByDeletion(NotificationRelatedType targetType, UUID targetId, UUID ownerId,
		List<ResolvedReport> reports, Cause cause, UUID removingAdminId) {

	public ReportsResolvedByDeletion {
		reports = List.copyOf(reports);
		Objects.requireNonNull(cause, "cause");
	}

	public ReportsResolvedByDeletion(NotificationRelatedType targetType, UUID targetId, UUID ownerId,
			List<ResolvedReport> reports, Cause cause) {
		this(targetType, targetId, ownerId, reports, cause, null);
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

	/** Keeps the acting administrator for BR-19 checks. It is never stored as a notification actor. */
	public static ReportsResolvedByDeletion adminRemoved(UUID adminId, NotificationRelatedType targetType,
			UUID targetId, UUID ownerId, List<ResolvedReport> reports) {
		return new ReportsResolvedByDeletion(targetType, targetId, ownerId, reports, Cause.ADMIN_REMOVED,
				Objects.requireNonNull(adminId, "adminId"));
	}

	public enum Cause {
		OWNER_DELETED, ADMIN_REMOVED
	}

	public record ResolvedReport(UUID reportId, UUID reporterId) {
	}
}
