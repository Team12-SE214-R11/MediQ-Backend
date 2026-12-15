package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@Testcontainers
class QuestionCommentNotificationIntegrationTest {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@LocalServerPort
	private int port;
	@Autowired
	private AccountRepository accounts;
	@Autowired
	private PasswordEncoder passwords;
	@Autowired
	private JdbcTemplate sql;

	@Test
	void firstBellRequestAfterAnotherMembersCommentShowsTheNewQuestionNotification() {
		var author = signIn("Question author");
		var responder = signIn("Question responder");
		UUID tag = sql.queryForObject("insert into tags (name) values ('Notification test') returning id", UUID.class);

		var question = author.post().uri("/questions").contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("title", "Synthetic question", "body", "Question for the notification test", "tagIds", List.of(tag)))
			.retrieve().toEntity(JsonNode.class);
		assertThat(question.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		String questionId = question.getBody().required("id").asString();
		assertThat(unreadCount(author)).isZero();

		var comment = responder.post().uri("/comments").contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("rootType", "QUESTION", "rootId", questionId, "content", "Synthetic answer"))
			.retrieve().toEntity(JsonNode.class);
		assertThat(comment.getStatusCode()).isEqualTo(HttpStatus.CREATED);

		// This is A's first poll after B's HTTP response. Each request has its own committed transaction.
		assertThat(unreadCount(author)).isEqualTo(1);
		var items = author.get().uri("/notifications?status=UNREAD").retrieve().body(JsonNode.class).required("items");
		assertThat(items.size()).isEqualTo(1);
		var notice = items.get(0);
		assertThat(notice.required("type").asString()).isEqualTo("COMMENT_ON_QUESTION");
		assertThat(notice.required("status").asString()).isEqualTo("UNREAD");
		assertThat(notice.required("summary").asString()).contains("Question responder");
		var target = notice.required("target");
		assertThat(target.required("targetType").asString()).isEqualTo("QUESTION");
		assertThat(target.required("targetId").asString()).isEqualTo(questionId);
		assertThat(target.required("contentAvailable").asBoolean()).isTrue();
		assertThat(unreadCount(responder)).isZero();

		var read = author.patch().uri("/notifications/{id}/read", notice.required("id").asString())
			.retrieve().body(JsonNode.class);
		assertThat(read.required("status").asString()).isEqualTo("READ");
		assertThat(unreadCount(author)).isZero();
	}

	private int unreadCount(RestClient session) {
		return session.get().uri("/notifications/unread-count").retrieve().body(JsonNode.class)
			.required("unreadCount").asInt();
	}

	private RestClient signIn(String displayName) {
		String username = "bell_" + UUID.randomUUID().toString().substring(0, 12);
		String email = username + "@example.test";
		String password = UUID.randomUUID() + "aA1!";
		var account = Account.createNormalUser(email, username, displayName, passwords.encode(password), Instant.now());
		account.markEmailVerified();
		accounts.saveAndFlush(account);

		var client = RestClient.create("http://127.0.0.1:" + port + "/api/v1");
		var login = client.post().uri("/auth/login").contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("email", email, "password", password)).retrieve().body(JsonNode.class);
		return client.mutate().defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + login.required("accessToken").asString())
			.build();
	}
}
