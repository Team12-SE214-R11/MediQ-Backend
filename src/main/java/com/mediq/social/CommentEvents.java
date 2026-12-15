package com.mediq.social;

import java.util.UUID;

import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.notification.CommentCreatedEvent;
import com.mediq.notification.NotificationService.NotificationRelatedType;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
public class CommentEvents {
	private final ApplicationEventPublisher events;

	public CommentEvents(ApplicationEventPublisher events) {
		this.events = events;
	}

	public void created(UUID commentId, UUID actorId, UUID recipientId, RootType rootType, UUID rootId,
			UUID parentCommentId) {
		NotificationRelatedType target = parentCommentId == null
				? NotificationRelatedType.valueOf(rootType.name()) : NotificationRelatedType.COMMENT;
		events.publishEvent(new CommentCreatedEvent(commentId, actorId, recipientId, target,
				parentCommentId == null ? rootId : parentCommentId));
	}

	public void deleted(UUID commentId, UUID authorId) {
		events.publishEvent(ContentDeletedEvent.commentDeletedByAuthor(commentId, authorId));
	}
}
