package com.mediq.content;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.content.ContentRootService.Root;
import com.mediq.content.ContentRootService.RootType;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ContentRootRepository {
	private static final RowMapper<Root> ROOT_MAPPER = (row, number) -> new Root(row.getObject("id", UUID.class),
			row.getObject("author_id", UUID.class), row.getString("title"));

	private final JdbcClient jdbc;

	ContentRootRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Root> findActive(RootType type, UUID id) {
		return jdbc.sql(activeRoots(type) + " and id = :id").param("id", id).query(ROOT_MAPPER).optional();
	}

	Map<UUID, Root> findActive(RootType type, Collection<UUID> ids) {
		return jdbc.sql(activeRoots(type) + " and id in (:ids)").param("ids", ids).query(ROOT_MAPPER).list()
			.stream().collect(Collectors.toMap(Root::id, Function.identity()));
	}

	boolean exists(RootType type, UUID id) {
		return jdbc.sql("select exists (select 1 from " + table(type) + " where id = :id)")
			.param("id", id).query(Boolean.class).single();
	}

	Optional<Root> lockActive(RootType type, UUID id) {
		return jdbc.sql(activeRoots(type) + " and id = :id for update").param("id", id)
			.query(ROOT_MAPPER).optional();
	}

	int incrementArticleScore(UUID id, int delta) {
		return jdbc.sql("""
				update articles set score = score + :delta
				where id = :id and status = 'ACTIVE' and deleted_at is null
				""").param("delta", delta).param("id", id).update();
	}

	private static String activeRoots(RootType type) {
		return "select id, author_id, title from " + table(type) + " where status = 'ACTIVE' and deleted_at is null";
	}

	private static String table(RootType type) {
		return switch (type) {
			case QUESTION -> "questions";
			case ARTICLE -> "articles";
		};
	}
}
