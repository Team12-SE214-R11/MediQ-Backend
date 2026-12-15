package com.mediq.notification;

import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;

/** The target is the immediate parent for a reply, otherwise the root question or article. */
public record CommentCreatedEvent(UUID commentId, UUID actorId, UUID recipientId,
		NotificationRelatedType targetType, UUID targetId) {
}
