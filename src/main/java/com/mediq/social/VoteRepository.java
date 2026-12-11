package com.mediq.social;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.social.entity.Vote;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VoteRepository extends JpaRepository<Vote, UUID> {

	// Explicit equality keeps account lookups from matching votes anonymized under BR-27.
	@Query("""
			select vote from Vote vote
			where vote.accountId = :accountId and vote.targetType = :targetType and vote.targetId = :targetId
			""")
	Optional<Vote> findByAccountIdAndTargetTypeAndTargetId(@Param("accountId") UUID accountId,
			@Param("targetType") Vote.TargetType targetType, @Param("targetId") UUID targetId);

	@Query("""
			select vote.state from Vote vote
			where vote.accountId = :accountId and vote.targetType = :targetType and vote.targetId = :targetId
			""")
	Optional<Vote.State> findState(@Param("accountId") UUID accountId, @Param("targetType") Vote.TargetType targetType,
			@Param("targetId") UUID targetId);

	@Modifying
	@Query(value = """
			insert into votes (account_id, target_type, target_id, state)
			values (:accountId, :targetType, :targetId, :state)
			on conflict (account_id, target_type, target_id) do update set state = excluded.state
			where votes.state is distinct from excluded.state
			""", nativeQuery = true)
	void upsertState(@Param("accountId") UUID accountId, @Param("targetType") String targetType,
			@Param("targetId") UUID targetId, @Param("state") String state);

	@Query(value = """
			select target_id as "targetId",
			       count(*) filter (where state = 'UPVOTE') as "upvoteCount",
			       count(*) filter (where state = 'DOWNVOTE') as "downvoteCount",
			       coalesce(max(state) filter (where account_id = :accountId), 'NONE') as "myVote"
			from votes
			where target_type = :targetType and target_id in (:targetIds) and state <> 'NONE'
			group by target_id
			""", nativeQuery = true)
	List<VoteTally> findTallies(@Param("targetType") String targetType, @Param("targetIds") Collection<UUID> targetIds,
			@Param("accountId") UUID accountId);

	interface VoteTally {

		UUID getTargetId();

		long getUpvoteCount();

		long getDownvoteCount();

		String getMyVote();

	}
}
