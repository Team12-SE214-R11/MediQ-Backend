package com.mediq.notification.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.notification.entity.Notification.Status;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record NotificationItem(UUID id, NotificationType type, String title, String summary, Status status,
		Target target, Instant createdAt, Instant readAt) {

	@JsonInclude(JsonInclude.Include.ALWAYS)
	public record Target(NotificationRelatedType targetType, UUID targetId, NotificationRelatedType rootType,
			UUID rootId, boolean contentAvailable) {
	}
}
