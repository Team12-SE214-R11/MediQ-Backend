package com.mediq.social.internal;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.mediq.content.AuthorSpecialtyLookup;
import com.mediq.content.ContentEngagementLookup;
import com.mediq.content.MyVote;
import com.mediq.content.RevisionTargetLookup;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What {@code content} needs from tables that {@code social} and {@code verification} own: comment counts, votes and
 * bookmarks of a viewer, comment liveness, and the specialty of verified doctors. Plain grouped SQL keeps each call
 * at a fixed number of queries for a whole page.
 */
@Component
class SocialReadModel implements ContentEngagementLookup, AuthorSpecialtyLookup, RevisionTargetLookup {

	private final JdbcClient jdbc;

	SocialReadModel(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, Engagement> engagementOf(Kind kind, Collection<UUID> contentIds, UUID viewerId) {
		Map<UUID, Engagement> result = new HashMap<>();
		if (contentIds.isEmpty()) {
			return result;
		}
		// A comment counts while it is not deleted; replies count as well.
		Map<UUID, Integer> comments = new HashMap<>();
		jdbc.sql("""
				select root_id, count(*) as total from comments
				where root_type = :type and root_id in (:ids) and deleted_at is null
				group by root_id
				""")
			.param("type", kind.name())
			.param("ids", contentIds)
			.query(rs -> {
				comments.put(rs.getObject("root_id", UUID.class), rs.getInt("total"));
			});

		Map<UUID, Integer> upvotes = new HashMap<>();
		Map<UUID, Integer> downvotes = new HashMap<>();
		Map<UUID, MyVote> myVotes = new HashMap<>();
		if (kind == Kind.ARTICLE) {
			jdbc.sql("""
					select target_id, state, count(*) as total from votes
					where target_type = 'ARTICLE' and target_id in (:ids) and state in ('UPVOTE', 'DOWNVOTE')
					group by target_id, state
					""")
				.param("ids", contentIds)
				.query(rs -> {
					UUID id = rs.getObject("target_id", UUID.class);
					if ("UPVOTE".equals(rs.getString("state"))) {
						upvotes.put(id, rs.getInt("total"));
					}
					else {
						downvotes.put(id, rs.getInt("total"));
					}
				});
			jdbc.sql("""
					select target_id, state from votes
					where account_id = :viewer and target_type = 'ARTICLE' and target_id in (:ids)
					""")
				.param("viewer", viewerId)
				.param("ids", contentIds)
				.query(rs -> {
					myVotes.put(rs.getObject("target_id", UUID.class), MyVote.valueOf(rs.getString("state")));
				});
		}

		Map<UUID, Boolean> bookmarks = new HashMap<>();
		jdbc.sql("""
				select target_id from bookmarks
				where account_id = :viewer and target_type = :type and target_id in (:ids)
				""")
			.param("viewer", viewerId)
			.param("type", kind.name())
			.param("ids", contentIds)
			.query(rs -> {
				bookmarks.put(rs.getObject("target_id", UUID.class), Boolean.TRUE);
			});

		for (UUID id : contentIds) {
			result.put(id, new Engagement(comments.getOrDefault(id, 0), upvotes.getOrDefault(id, 0),
					downvotes.getOrDefault(id, 0), myVotes.getOrDefault(id, MyVote.NONE),
					bookmarks.containsKey(id)));
		}
		return result;
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, String> specialtyOf(Collection<UUID> accountIds) {
		Map<UUID, String> result = new HashMap<>();
		if (accountIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				select p.account_id, p.specialty from doctor_profiles p
				join accounts a on a.id = p.account_id
				where p.account_id in (:ids) and a.role = 'VERIFIED_DOCTOR' and a.deleted_at is null
				""")
			.param("ids", accountIds)
			.query(rs -> {
				result.put(rs.getObject("account_id", UUID.class), rs.getString("specialty"));
			});
		return result;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isActiveComment(UUID commentId) {
		Integer count = jdbc.sql("select count(*) from comments where id = :id and deleted_at is null")
			.param("id", commentId)
			.query(Integer.class)
			.single();
		return count != null && count > 0;
	}

}
