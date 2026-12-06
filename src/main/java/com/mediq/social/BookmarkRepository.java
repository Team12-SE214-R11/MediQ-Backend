package com.mediq.social;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.social.entity.Bookmark;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookmarkRepository extends JpaRepository<Bookmark, UUID> {

	boolean existsByAccountIdAndTargetTypeAndTargetId(UUID accountId, Bookmark.TargetType targetType, UUID targetId);

	List<Bookmark> findByAccountIdOrderByCreatedAtDescIdDesc(UUID accountId, Limit limit);

	/** Continues the descending feed strictly after the cursor's (createdAt, id) position. */
	@Query("""
			select bookmark from Bookmark bookmark
			where bookmark.accountId = :accountId
			  and (bookmark.createdAt, bookmark.id) < (:createdAt, :id)
			order by bookmark.createdAt desc, bookmark.id desc
			""")
	List<Bookmark> findByAccountIdAfter(@Param("accountId") UUID accountId, @Param("createdAt") Instant createdAt,
			@Param("id") UUID id, Limit limit);
}
