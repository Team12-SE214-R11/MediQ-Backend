package com.mediq.social;

import java.util.Optional;
import java.util.UUID;

import com.mediq.social.entity.Vote;
import org.springframework.data.jpa.repository.JpaRepository;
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
}
