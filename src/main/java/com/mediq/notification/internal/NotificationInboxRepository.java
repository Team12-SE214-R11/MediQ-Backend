package com.mediq.notification.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.Cursor;
import com.mediq.notification.NotificationService.Filter;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.notification.dto.MarkAllReadResponse;
import com.mediq.notification.dto.NotificationItem.Target;
import com.mediq.notification.entity.Notification.Status;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class NotificationInboxRepository {

	// Limit the inbox before resolving targets. Keep deleted comments for their root coordinates only.
	private static final String PAGE = """
			with inbox as (
			    select id, type, title, summary, status, created_at, read_at, actor_id, related_type, related_id
			    from notifications
			    where recipient_id = :recipient %s %s
			    order by created_at desc, id desc
			    limit :limit
			)
			select n.id, n.type, n.title, n.summary, n.status, n.created_at, n.read_at,
			       n.related_type, n.related_id, c.root_type, c.root_id, actor.display_name,
			       case n.related_type
			           when 'QUESTION' then q.id is not null
			           when 'ARTICLE' then a.id is not null
			           when 'COMMENT' then c.deleted_at is null and (q.id is not null or a.id is not null)
			           when 'ACCOUNT' then member.id is not null
			           when 'DOCTOR_VERIFICATION' then v.id is not null
			           else false
			       end as available
			from inbox n
			left join accounts actor on actor.id = n.actor_id
			    and n.type in ('COMMENT_ON_QUESTION', 'COMMENT_ON_ARTICLE', 'REPLY_TO_COMMENT')
			left join comments c on n.related_type = 'COMMENT' and c.id = n.related_id
			left join questions q on q.deleted_at is null
			    and q.id = case when n.related_type = 'QUESTION' then n.related_id else c.question_id end
			left join articles a on a.deleted_at is null
			    and a.id = case when n.related_type = 'ARTICLE' then n.related_id else c.article_id end
			left join accounts member on n.related_type = 'ACCOUNT' and member.id = n.related_id
			    and member.deleted_at is null and member.role <> 'ADMIN'
			left join doctor_verifications v on n.related_type = 'DOCTOR_VERIFICATION' and v.id = n.related_id
			    and v.account_id = :recipient
			order by n.created_at desc, n.id desc
			""";

	private final JdbcClient jdbc;

	NotificationInboxRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Entry> page(UUID recipientId, Filter filter, Optional<Cursor> after, int limit) {
		String sql = PAGE.formatted(filter == Filter.UNREAD ? "and status = 'UNREAD'" : "",
				after.isPresent() ? "and (created_at, id) < (:createdAt, :id)" : "");
		var query = jdbc.sql(sql).param("recipient", recipientId).param("limit", limit);
		after.ifPresent(cursor -> query.param("createdAt", cursor.createdAt().atOffset(java.time.ZoneOffset.UTC))
			.param("id", cursor.id()));
		return query.query((rs, index) -> {
			var readAt = rs.getObject("read_at", OffsetDateTime.class);
			var target = new Target(relatedType(rs.getString("related_type")), rs.getObject("related_id", UUID.class),
					relatedType(rs.getString("root_type")), rs.getObject("root_id", UUID.class), rs.getBoolean("available"));
			return new Entry(rs.getObject("id", UUID.class), NotificationType.valueOf(rs.getString("type")),
					rs.getString("title"), rs.getString("summary"), rs.getString("display_name"),
					Status.valueOf(rs.getString("status")), target, rs.getObject("created_at", OffsetDateTime.class).toInstant(),
					readAt == null ? null : readAt.toInstant());
		}).list();
	}

	private static NotificationRelatedType relatedType(String value) {
		return value == null ? null : NotificationRelatedType.valueOf(value);
	}

	// The literal predicate lets PostgreSQL use idx_notifications_recipient_unread even with a generic plan.
	long countUnread(UUID recipientId) {
		return jdbc.sql("select count(*) from notifications where recipient_id = :recipient and status = 'UNREAD'")
			.param("recipient", recipientId).query(Long.class).single();
	}

	Optional<Instant> markRead(UUID recipientId, UUID notificationId) {
		return jdbc.sql("""
				update notifications set status = 'READ', read_at = statement_timestamp()
				where recipient_id = :recipient and id = :id and status = 'UNREAD'
				returning read_at
				""")
			.param("recipient", recipientId).param("id", notificationId)
			.query((rs, index) -> rs.getObject("read_at", OffsetDateTime.class).toInstant()).optional();
	}

	Optional<Instant> findReadAt(UUID recipientId, UUID notificationId) {
		return jdbc.sql("""
				select read_at from notifications
				where recipient_id = :recipient and id = :id and status = 'READ'
				""")
			.param("recipient", recipientId).param("id", notificationId)
			.query((rs, index) -> rs.getObject("read_at", OffsetDateTime.class).toInstant()).optional();
	}

	MarkAllReadResponse markAllRead(UUID recipientId) {
		// One timestamp for the response and all changed rows, even when there is nothing left to mark.
		return jdbc.sql("""
				with changed as (
				    update notifications set status = 'READ', read_at = statement_timestamp()
				    where recipient_id = :recipient and status = 'UNREAD'
				    returning 1
				)
				select count(*) as updated_count, statement_timestamp() as read_at from changed
				""")
			.param("recipient", recipientId)
			.query((rs, index) -> new MarkAllReadResponse(rs.getLong("updated_count"),
					rs.getObject("read_at", OffsetDateTime.class).toInstant()))
			.single();
	}

	record Entry(UUID id, NotificationType type, String title, String summary, String actorName, Status status,
			Target target, Instant createdAt, Instant readAt) {
	}
}
