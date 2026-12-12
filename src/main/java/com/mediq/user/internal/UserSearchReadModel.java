package com.mediq.user.internal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.mediq.user.UserHit;
import com.mediq.user.UserSearchLookup;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account search for {@code GET /search?category=USERS}. It reads {@code doctor_profiles} only to leave out a hidden
 * profile (BR-32); the name comparison runs without a trigram index, like the doctor search.
 */
@Component
class UserSearchReadModel implements UserSearchLookup {

	private static final String LIKE = "like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'";

	private static final String FROM_WHERE = """
			from accounts a
			where a.role <> 'ADMIN' and a.status in ('ACTIVE', 'SUSPENDED') and a.deleted_at is null
			  and not exists (select 1 from doctor_profiles p where p.account_id = a.id and p.hidden)
			  and (not :excludeDoctors
			       or not (a.role = 'VERIFIED_DOCTOR' and a.status = 'ACTIVE'
			               and exists (select 1 from doctor_profiles p where p.account_id = a.id)))
			  and (fn_unaccent_immutable(lower(a.display_name)) %1$s
			       or fn_unaccent_immutable(lower(a.username)) %1$s
			       or fn_unaccent_immutable(lower(:q)) <%% fn_unaccent_immutable(lower(a.display_name)))
			""".formatted(LIKE);

	private static final String SELECT = """
			select a.id, a.status = 'SUSPENDED' as suspended, a.created_at,
			       cast(0.2 * word_similarity(fn_unaccent_immutable(lower(:q)), fn_unaccent_immutable(lower(a.display_name)))
			            + case when fn_unaccent_immutable(lower(a.display_name)) %s then 0.1 else 0.05 end
			            as double precision) as relevance
			""".formatted(LIKE);

	private final JdbcClient jdbc;

	UserSearchReadModel(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	@Transactional(readOnly = true)
	public Page<UserHit> searchUsers(String q, String likeText, boolean excludeDoctors, Pageable pageable) {
		Long total = jdbc.sql("select count(*) " + FROM_WHERE)
			.param("q", q)
			.param("likeText", likeText)
			.param("excludeDoctors", excludeDoctors)
			.query(Long.class)
			.single();
		List<UserHit> hits = jdbc
			.sql(SELECT + FROM_WHERE + " order by relevance desc, a.created_at desc, a.id desc limit :limit offset :offset")
			.param("q", q)
			.param("likeText", likeText)
			.param("excludeDoctors", excludeDoctors)
			.param("limit", pageable.getPageSize())
			.param("offset", pageable.getOffset())
			.query((rs, rowNum) -> new UserHit(rs.getObject("id", UUID.class), rs.getBoolean("suspended"),
					rs.getDouble("relevance"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list();
		return new PageImpl<>(hits, pageable, total == null ? 0 : total);
	}

}
