package com.mediq.notification;

import java.util.UUID;

import com.mediq.notification.entity.Notification.RelatedType;
import com.mediq.notification.entity.Notification.Type;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class NotificationWriteRepository {
	private final JdbcClient jdbc;

	NotificationWriteRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void insertIfDeliverable(Type type, UUID eventId, UUID actorId, UUID recipientId, RelatedType relatedType,
			UUID relatedId, String title, String summary) {
		jdbc.sql("""
				insert into notifications (recipient_id, actor_id, event_id, type, title, summary, related_type, related_id)
				select id, cast(:actor as uuid), :event, :type, :title, :summary, :relatedType, :related
				from accounts where id = :recipient and status <> 'DELETED' and id is distinct from cast(:actor as uuid)
				for no key update
				on conflict (event_id, recipient_id, type) do nothing
				""").param("actor", actorId).param("event", eventId).param("type", type.name())
			.param("title", title).param("summary", summary).param("relatedType", relatedType.name())
			.param("related", relatedId).param("recipient", recipientId).update();
	}
}
