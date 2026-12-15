package com.mediq.notification.internal;

import java.util.UUID;

import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class NotificationWriteRepository {
	private final JdbcClient jdbc;

	NotificationWriteRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void insertIfDeliverable(UUID recipientId, UUID actorId, UUID eventId, NotificationType type, String title,
			String summary, NotificationRelatedType relatedType, UUID relatedId) {
		// FOR SHARE blocks account deletion (BR-27) but allows simultaneous deliveries. A missing
		// recipient should still fail the FK and roll back the entire batch, unlike a deleted one.
		jdbc.sql("""
				insert into notifications (recipient_id, actor_id, event_id, type, title, summary, related_type, related_id)
				select :recipient, :actor, :event, :type, :title, :summary, :relatedType, :related
				where (select status from accounts where id = :recipient for share) is distinct from 'DELETED'
				on conflict (event_id, recipient_id, type) do nothing
				""")
			.param("recipient", recipientId)
			.param("actor", actorId)
			.param("event", eventId)
			.param("type", type.name())
			.param("title", title)
			.param("summary", summary)
			.param("relatedType", relatedType == null ? null : relatedType.name())
			.param("related", relatedId)
			.update();
	}
}
