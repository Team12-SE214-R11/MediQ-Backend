package com.mediq.social;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.mediq.social.dto.VoteResponse;
import com.mediq.social.entity.Vote.State;
import com.mediq.social.entity.Vote.TargetType;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VoteStatisticsService {

	private static final VoteResponse NO_VOTES = new VoteResponse(0, 0, 0, State.NONE);

	private final VoteRepository votes;

	public VoteStatisticsService(VoteRepository votes) {
		this.votes = votes;
	}

	/** Includes targets with no votes. Pass a null accountId when the caller may only see the totals. */
	@Transactional(readOnly = true)
	public Map<UUID, VoteResponse> summarize(TargetType targetType, Collection<UUID> targetIds, UUID accountId) {
		if (targetIds.isEmpty()) {
			return Map.of();
		}
		Map<UUID, VoteResponse> summaries = new HashMap<>();
		for (UUID targetId : targetIds) {
			summaries.put(targetId, NO_VOTES);
		}
		for (VoteRepository.VoteTally tally : votes.findTallies(targetType.name(), targetIds, accountId)) {
			long upvotes = tally.getUpvoteCount();
			long downvotes = tally.getDownvoteCount();
			summaries.put(tally.getTargetId(),
					new VoteResponse(upvotes, downvotes, upvotes - downvotes, State.valueOf(tally.getMyVote())));
		}
		return summaries;
	}

}
