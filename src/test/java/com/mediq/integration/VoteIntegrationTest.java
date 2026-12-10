package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.Role;
import com.mediq.social.VoteRepository;
import com.mediq.social.VoteService;
import com.mediq.social.VoteStatisticsService;
import com.mediq.social.dto.VoteResponse;
import com.mediq.social.entity.Vote.State;
import com.mediq.social.entity.Vote.TargetType;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@Testcontainers
class VoteIntegrationTest {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private VoteService votes;
	@Autowired
	private VoteStatisticsService statistics;
	@Autowired
	private VoteRepository voteRows;
	@Autowired
	private JdbcTemplate sql;

	@Test
	void serializesTenVotersAndTenRetriesOnAnArticleWithoutLosingScore() throws Exception {
		UUID author = insertMember(Role.VERIFIED_DOCTOR);
		UUID article = insertArticle(author);
		List<UUID> accounts = IntStream.range(0, 10)
			.mapToObj(index -> index == 0 ? author : insertMember(Role.NORMAL_USER)).toList();

		assertThat(voteConcurrently(accounts, article, State.UPVOTE)).extracting(VoteResponse::score)
			.containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
		assertThat(sql.queryForObject("select score from articles where id = ?", Integer.class, article)).isEqualTo(10);

		List<UUID> sameVoter = IntStream.range(0, 10).mapToObj(index -> author).toList();
		assertThat(voteConcurrently(sameVoter, article, State.DOWNVOTE))
			.containsOnly(new VoteResponse(9, 1, 8, State.DOWNVOTE));
		assertThat(sql.queryForObject("select score from articles where id = ?", Integer.class, article)).isEqualTo(8);
		assertThat(sql.queryForObject("select count(*) from votes where target_id = ?", Long.class, article)).isEqualTo(10);
		assertNoNotifications(author);

		sql.update("update accounts set status = 'DELETED' where id = ?", accounts.getLast());
		assertThat(statistics.summarize(TargetType.ARTICLE, List.of(article), null)).containsEntry(article,
				new VoteResponse(9, 1, 8, State.NONE));
	}

	@Test
	void switchesAndWithdrawsASelfVoteInPlaceAndRejectsCommentsOnDeletedRoots() {
		UUID author = insertMember(Role.VERIFIED_DOCTOR);
		UUID article = insertArticle(author);
		UUID comment = UUID.randomUUID();
		sql.update("insert into comments (id, author_id, article_id, content) values (?, ?, ?, 'Vote test comment')",
				comment, author, article);

		assertThat(votes.setVote(author, TargetType.COMMENT, comment, State.NONE))
			.isEqualTo(new VoteResponse(0, 0, 0, State.NONE));
		var initialVote = voteRows.findByAccountIdAndTargetTypeAndTargetId(author, TargetType.COMMENT, comment)
			.orElseThrow();
		assertThat(initialVote.getState()).isEqualTo(State.NONE);

		assertThat(votes.setVote(author, TargetType.COMMENT, comment, State.UPVOTE))
			.isEqualTo(new VoteResponse(1, 0, 1, State.UPVOTE));
		assertThat(voteRows.findById(initialVote.getId()).orElseThrow().getState()).isEqualTo(State.UPVOTE);
		assertThat(votes.setVote(author, TargetType.COMMENT, comment, State.DOWNVOTE))
			.isEqualTo(new VoteResponse(0, 1, -1, State.DOWNVOTE));
		assertThat(sql.queryForObject("select score from comments where id = ?", Integer.class, comment)).isEqualTo(-1);
		assertThat(votes.setVote(author, TargetType.COMMENT, comment, State.NONE))
			.isEqualTo(new VoteResponse(0, 0, 0, State.NONE));
		var withdrawn = voteRows.findById(initialVote.getId()).orElseThrow();
		assertThat(withdrawn.getState()).isEqualTo(State.NONE);
		assertThat(withdrawn.getUpdatedAt()).isNotNull();
		assertThat(sql.queryForObject("select score from comments where id = ?", Integer.class, comment)).isZero();
		assertNoNotifications(author);

		sql.update("update articles set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED' where id = ?",
				article);
		assertThatThrownBy(() -> votes.setVote(author, TargetType.ARTICLE, article, State.UPVOTE))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
		assertThatThrownBy(() -> votes.setVote(author, TargetType.COMMENT, comment, State.UPVOTE))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	private List<VoteResponse> voteConcurrently(List<UUID> accounts, UUID article, State state) throws Exception {
		CountDownLatch ready = new CountDownLatch(accounts.size());
		CountDownLatch start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(accounts.size())) {
			var requests = accounts.stream().map(account -> executor.submit(() -> {
				ready.countDown();
				assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
				return votes.setVote(account, TargetType.ARTICLE, article, state);
			})).toList();
			assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			var results = new ArrayList<VoteResponse>(requests.size());
			for (var request : requests) {
				results.add(request.get(30, TimeUnit.SECONDS));
			}
			return results;
		}
	}

	private UUID insertMember(Role role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Vote test user', 'unused-hash', true, ?)
				""", id, id + "@example.test", "vote." + id, role.name());
		return id;
	}

	private UUID insertArticle(UUID author) {
		UUID id = UUID.randomUUID();
		sql.update("insert into articles (id, author_id, title, body) values (?, ?, 'Vote test article', 'Example text')",
				id, author);
		return id;
	}

	private void assertNoNotifications(UUID author) {
		assertThat(sql.queryForObject("select count(*) from notifications where recipient_id = ?", Long.class, author))
			.isZero();
	}

}
