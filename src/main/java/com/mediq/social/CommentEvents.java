package com.mediq.social;

import java.util.List;
import java.util.UUID;

import com.mediq.content.ContentRootService.RootType;
import com.mediq.notification.NotificationDelivery;

import org.springframework.stereotype.Component;

@Component
public class CommentEvents {
	private final NotificationDelivery notifications;
	private final List<CommentDeletionParticipant> deletionParticipants;

	public CommentEvents(NotificationDelivery notifications, List<CommentDeletionParticipant> deletionParticipants) {
		this.notifications = notifications;
		this.deletionParticipants = deletionParticipants;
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
		deletionParticipants.forEach(participant -> participant.onCommentDeleted(commentId, authorId));
	}

	public List<UUID> deletionRecipients(UUID commentId) {
		return deletionParticipants.stream().flatMap(participant -> participant.notificationRecipients(commentId).stream())
			.toList();
	}
}
