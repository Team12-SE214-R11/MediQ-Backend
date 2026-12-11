package com.mediq.social;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
class CommentRevisionRepository {

	private final JdbcTemplate jdbc;

	CommentRevisionRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Caller holds the comment row lock when editing an existing comment. */
	void append(UUID commentId, UUID editorId, String content, List<UUID> imageIds) {
		jdbc.update("""
				insert into revisions (editor_id, content_type, content_id, number, body_snapshot, image_ids)
				select ?, 'COMMENT', ?, coalesce(max(number), 0) + 1, ?, ?
				from revisions where content_type = 'COMMENT' and content_id = ?
				""", editorId, commentId, content, new SqlArrayValue("uuid", imageIds.toArray()), commentId);
	}

}
