package com.mediq.verification.internal;

import java.util.List;
import java.util.UUID;

import com.mediq.content.DoctorHit;
import com.mediq.content.DoctorSearchLookup;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Doctor search for {@code GET /search}, over tables that {@code verification} and {@code user} own. The number of
 * verified doctors is small (MVP), so the name and specialty comparisons run without a trigram index.
 */
@Component
class DoctorSearchReadModel implements DoctorSearchLookup {

	private static final String LIKE = "like '%' || fn_unaccent_immutable(lower(:likeText)) || '%' escape '!'";

	private static final String FROM_WHERE = """
			from doctor_profiles p
			join accounts a on a.id = p.account_id
			where p.hidden = false and a.role = 'VERIFIED_DOCTOR' and a.status = 'ACTIVE' and a.deleted_at is null
			  and (fn_unaccent_immutable(lower(a.display_name)) %1$s
			       or fn_unaccent_immutable(lower(a.username)) %1$s
			       or fn_unaccent_immutable(lower(p.specialty)) %1$s
			       or fn_unaccent_immutable(lower(p.professional_title)) %1$s
			       or fn_unaccent_immutable(lower(p.workplace)) %1$s
			       or fn_unaccent_immutable(lower(:q)) <%% fn_unaccent_immutable(lower(a.display_name))
			       or fn_unaccent_immutable(lower(:q)) <%% fn_unaccent_immutable(lower(p.specialty)))
			""".formatted(LIKE);

	private static final String SELECT = """
			select p.account_id, p.specialty, p.professional_title, p.workplace, p.created_at,
			       cast(0.2 * greatest(
			                word_similarity(fn_unaccent_immutable(lower(:q)), fn_unaccent_immutable(lower(a.display_name))),
			                word_similarity(fn_unaccent_immutable(lower(:q)), fn_unaccent_immutable(lower(p.specialty))))
			            + case when fn_unaccent_immutable(lower(a.display_name)) %s then 0.1 else 0.05 end
			            as double precision) as relevance
			""".formatted(LIKE);

	private final JdbcClient jdbc;

	DoctorSearchReadModel(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	@Transactional(readOnly = true)
	public Page<DoctorHit> searchDoctors(String q, String likeText, Pageable pageable) {
		Long total = jdbc.sql("select count(*) " + FROM_WHERE)
			.param("q", q)
			.param("likeText", likeText)
			.query(Long.class)
			.single();
		List<DoctorHit> hits = jdbc
			.sql(SELECT + FROM_WHERE + " order by relevance desc, p.created_at desc, p.id desc limit :limit offset :offset")
			.param("q", q)
			.param("likeText", likeText)
			.param("limit", pageable.getPageSize())
			.param("offset", pageable.getOffset())
			.query((rs, rowNum) -> new DoctorHit(rs.getObject("account_id", UUID.class), rs.getString("specialty"),
					rs.getString("professional_title"), rs.getString("workplace"), rs.getDouble("relevance"),
					rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()))
			.list();
		return new PageImpl<>(hits, pageable, total == null ? 0 : total);
	}

}
