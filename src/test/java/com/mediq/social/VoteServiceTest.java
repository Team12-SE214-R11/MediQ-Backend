package com.mediq.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.content.ContentRootService;
import com.mediq.content.ContentRootService.RootType;
import com.mediq.social.dto.VoteResponse;
import com.mediq.social.entity.Vote.State;
import com.mediq.social.entity.Vote.TargetType;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class VoteServiceTest {

	@Mock
	private SocialActorAccess actors;
	@Mock
	private ContentRootService roots;
	@Mock
	private CommentService comments;
	@Mock
	private CommentRepository commentRepository;
	@Mock
	private VoteRepository votes;
	@Mock
	private VoteStatisticsService statistics;
	@InjectMocks
	private VoteService service;

	@ParameterizedTest
	@CsvSource({ "NONE,UPVOTE,1", "NONE,DOWNVOTE,-1", "UPVOTE,DOWNVOTE,-2", "DOWNVOTE,UPVOTE,2",
			"UPVOTE,NONE,-1", "DOWNVOTE,NONE,1" })
	void updatesScoreByStateDifferenceAfterLockingAccountAndArticle(State previous, State next, int delta) {
		UUID voter = UUID.randomUUID();
		UUID article = UUID.randomUUID();
		VoteResponse summary = new VoteResponse(0, 0, 0, next);
		when(votes.findState(voter, TargetType.ARTICLE, article)).thenReturn(Optional.of(previous));
		when(statistics.summarize(TargetType.ARTICLE, List.of(article), voter)).thenReturn(Map.of(article, summary));

		assertThat(service.setVote(voter, TargetType.ARTICLE, article, next)).isSameAs(summary);

		var order = inOrder(actors, roots, votes, statistics);
		order.verify(actors).lockMember(voter);
		order.verify(roots).lockActive(RootType.ARTICLE, article);
		order.verify(votes).findState(voter, TargetType.ARTICLE, article);
		order.verify(votes).upsertState(voter, "ARTICLE", article, next.name());
		order.verify(roots).incrementArticleScore(article, delta);
		order.verify(statistics).summarize(TargetType.ARTICLE, List.of(article), voter);
	}

}
