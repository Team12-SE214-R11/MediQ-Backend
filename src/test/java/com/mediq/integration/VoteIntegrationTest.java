package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.JwtTokenProvider;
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
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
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
	@Autowired
	private JwtTokenProvider tokens;
	@Autowired
	private JsonMapper json;
	@LocalServerPort
	private int port;

	@Test
	void serializesTenVotersAndTenRetriesOnAnArticleWithoutLosingScore() throws Exception {
		UUID author = insertMember(Role.VERIFIED_DOCTOR);
		UUID article = insertArticle(author);
		List<UUID> accounts = IntStream.range(0, 10)
			.mapToObj(index -> index == 0 ? author : insertMember(Role.NORMAL_USER)).toList();

		List<String> voters = accounts.stream()
			.map(id -> tokens.issueAccessToken(id, id.equals(author) ? Role.VERIFIED_DOCTOR : Role.NORMAL_USER, "ACTIVE").token())
			.toList();
		URI detail = URI.create("http://127.0.0.1:" + port + "/api/v1/articles/" + article);
		URI vote = URI.create(detail + "/vote");
		try (HttpClient http = HttpClient.newHttpClient()) {
			assertThat(voteConcurrently(http, vote, voters, State.UPVOTE)).extracting(VoteResponse::score)
				.containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
			assertThat(sql.queryForObject("select score from articles where id = ?", Integer.class, article)).isEqualTo(10);

			List<String> retries = Collections.nCopies(10, voters.getFirst());
			assertThat(voteConcurrently(http, vote, retries, State.DOWNVOTE))
				.containsOnly(new VoteResponse(9, 1, 8, State.DOWNVOTE));
			assertArticleVotes(http, detail, voters.getFirst(), State.DOWNVOTE);
			assertArticleVotes(http, detail, voters.getLast(), State.UPVOTE);
		}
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

	private List<VoteResponse> voteConcurrently(HttpClient http, URI uri, List<String> voters, State state) throws Exception {
		CountDownLatch ready = new CountDownLatch(voters.size());
		CountDownLatch start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(voters.size())) {
			var requests = voters.stream().map(token -> executor.submit(() -> {
				HttpRequest vote = request(uri, token)
					.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
					.PUT(HttpRequest.BodyPublishers.ofString("{\"state\":\"" + state + "\"}"))
					.build();
				ready.countDown();
				assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
				var response = http.send(vote, HttpResponse.BodyHandlers.ofByteArray());
				assertThat(response.statusCode()).isEqualTo(200);
				return json.readValue(response.body(), VoteResponse.class);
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

	private void assertArticleVotes(HttpClient http, URI uri, String token, State myVote) throws Exception {
		var response = http.send(request(uri, token).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
		assertThat(response.statusCode()).isEqualTo(200);
		var article = json.readTree(response.body());
		assertThat(article.required("upvoteCount").intValue()).isEqualTo(9);
		assertThat(article.required("downvoteCount").intValue()).isEqualTo(1);
		assertThat(article.required("score").intValue()).isEqualTo(8);
		assertThat(article.required("myVote").asString()).isEqualTo(myVote.name());
	}

	private static HttpRequest.Builder request(URI uri, String token) {
		return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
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
