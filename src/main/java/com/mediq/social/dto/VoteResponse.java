package com.mediq.social.dto;

import com.mediq.social.entity.Vote.State;

public record VoteResponse(long upvoteCount, long downvoteCount, long score, State myVote) {
}
