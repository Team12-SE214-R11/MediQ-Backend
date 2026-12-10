package com.mediq.social;

import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.content.ContentRootService;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.social.dto.VoteResponse;
import com.mediq.social.entity.Vote.State;
import com.mediq.social.entity.Vote.TargetType;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VoteService {

	private final SocialActorAccess actors;
	private final ContentRootService roots;
	private final CommentService comments;
	private final CommentRepository commentRepository;
	private final VoteRepository votes;
	private final VoteStatisticsService statistics;

	public VoteService(SocialActorAccess actors, ContentRootService roots, CommentService comments,
			CommentRepository commentRepository, VoteRepository votes, VoteStatisticsService statistics) {
		this.actors = actors;
		this.roots = roots;
		this.comments = comments;
		this.commentRepository = commentRepository;
		this.votes = votes;
		this.statistics = statistics;
	}

	@Transactional
	public VoteResponse setVote(UUID accountId, TargetType targetType, UUID targetId, State state) {
		// Match account deletion and comment mutations: lock the voter, then the root, then the comment when present.
		actors.lockMember(accountId);
		switch (targetType) {
			case ARTICLE -> roots.lockActive(RootType.ARTICLE, targetId);
			case COMMENT -> comments.lockActiveComment(targetId);
		}

		var previous = votes.findState(accountId, targetType, targetId);
		// An explicit first vote creates a row even if it contributes no points (REQ-SOC-014/015).
		if (previous.orElse(null) != state) {
			votes.upsertState(accountId, targetType.name(), targetId, state.name());
		}
		int delta = points(state) - points(previous.orElse(State.NONE));
		if (delta != 0) {
			incrementScore(targetType, targetId, delta);
		}
		return statistics.summarize(targetType, List.of(targetId), accountId).get(targetId);
	}

	private void incrementScore(TargetType targetType, UUID targetId, int delta) {
		switch (targetType) {
			case ARTICLE -> roots.incrementArticleScore(targetId, delta);
			case COMMENT -> {
				if (commentRepository.incrementScore(targetId, delta) != 1) {
					throw AppException.notFound();
				}
			}
		}
	}

	private static int points(State state) {
		return switch (state) {
			case UPVOTE -> 1;
			case DOWNVOTE -> -1;
			case NONE -> 0;
		};
	}

}
