package com.mediq.social;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.social.entity.Bookmark;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookmarkRepository extends JpaRepository<Bookmark, UUID> {

	boolean existsByAccountIdAndTargetTypeAndTargetId(UUID accountId, Bookmark.TargetType targetType, UUID targetId);

	@Modifying
	@Query(value = """
			insert into bookmarks (account_id, target_type, target_id)
			values (:accountId, :targetType, :targetId)
			on conflict (account_id, target_type, target_id) do nothing
			""", nativeQuery = true)
	void insertIfAbsent(@Param("accountId") UUID accountId, @Param("targetType") String targetType,
			@Param("targetId") UUID targetId);

	@Query("""
			select bookmark.createdAt from Bookmark bookmark
			where bookmark.accountId = :accountId and bookmark.targetType = :targetType and bookmark.targetId = :targetId
			""")
	Optional<Instant> findBookmarkedAt(@Param("accountId") UUID accountId,
			@Param("targetType") Bookmark.TargetType targetType, @Param("targetId") UUID targetId);

	@Modifying
	@Query("""
			delete from Bookmark bookmark
			where bookmark.accountId = :accountId and bookmark.targetType = :targetType and bookmark.targetId = :targetId
			""")
	int deleteForTarget(@Param("accountId") UUID accountId, @Param("targetType") Bookmark.TargetType targetType,
			@Param("targetId") UUID targetId);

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
