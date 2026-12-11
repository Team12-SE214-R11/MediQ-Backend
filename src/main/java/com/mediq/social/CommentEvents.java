package com.mediq.social;

import java.util.UUID;

import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.notification.NotificationDelivery;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
public class CommentEvents {
	private final NotificationDelivery notifications;
	private final ApplicationEventPublisher events;

	public CommentEvents(NotificationDelivery notifications, ApplicationEventPublisher events) {
		this.notifications = notifications;
		this.events = events;
	}

	public void created(UUID commentId, UUID actorId, UUID recipientId, RootType rootType, UUID rootId,
			UUID parentCommentId) {
		if (parentCommentId != null) {
			notifications.replyToComment(commentId, actorId, recipientId, parentCommentId);
		}
		else if (rootType == RootType.QUESTION) {
			notifications.commentOnQuestion(commentId, actorId, recipientId, rootId);
		}
		else {
			notifications.commentOnArticle(commentId, actorId, recipientId, rootId);
		}
	}

	public void deleted(UUID commentId, UUID authorId) {
		events.publishEvent(ContentDeletedEvent.commentDeletedByAuthor(commentId, authorId));
	}
}
