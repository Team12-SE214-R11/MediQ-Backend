package com.mediq.notification;

import java.util.UUID;

import com.mediq.notification.entity.Notification.RelatedType;
import com.mediq.notification.entity.Notification.Type;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes notifications in the transaction of the triggering domain event. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationDelivery {
	private final NotificationWriteRepository notifications;

	public NotificationDelivery(NotificationWriteRepository notifications) {
		this.notifications = notifications;
	}

	public void commentOnQuestion(UUID commentId, UUID actorId, UUID recipientId, UUID questionId) {
		notifications.insertIfDeliverable(Type.COMMENT_ON_QUESTION, commentId, actorId, recipientId,
				RelatedType.QUESTION, questionId,
				"Bình luận mới", "Có bình luận mới trên câu hỏi của bạn.");
	}

	public void commentOnArticle(UUID commentId, UUID actorId, UUID recipientId, UUID articleId) {
		notifications.insertIfDeliverable(Type.COMMENT_ON_ARTICLE, commentId, actorId, recipientId,
				RelatedType.ARTICLE, articleId,
				"Bình luận mới", "Có bình luận mới trên bài viết của bạn.");
	}

	public void replyToComment(UUID replyId, UUID actorId, UUID recipientId, UUID parentId) {
		notifications.insertIfDeliverable(Type.REPLY_TO_COMMENT, replyId, actorId, recipientId, RelatedType.COMMENT, parentId,
				"Phản hồi mới", "Có phản hồi mới cho bình luận của bạn.");
	}

}
