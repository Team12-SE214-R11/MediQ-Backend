package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.notification.ReportsResolvedByDeletion;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionOperations;

@SpringBootTest(properties = "mediq.scheduling.enabled=false")
@AutoConfigureMockMvc
@RecordApplicationEvents
@Testcontainers
class AdminRemovalNotificationIntegrationTest {

	// A private database allows a real notification write to fail without affecting other tests.
	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatabase(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private JwtTokenProvider tokens;
	@Autowired
	private ApplicationEventPublisher publisher;
	@Autowired
	private TransactionOperations transactions;

	@Test
	void removalCommitsThroughNotificationFailureAndReplayedEventsKeepTheirRecipientsAndFirstReadTime(
			@Autowired ApplicationEvents recorded) throws Exception {
		UUID admin = sql.queryForList("select id from accounts where role = 'ADMIN'", UUID.class)
			.stream().findFirst().orElseGet(() -> account(Role.ADMIN));
		UUID author = account(Role.NORMAL_USER);
		UUID commenter = account(Role.NORMAL_USER);
		UUID firstReporter = account(Role.NORMAL_USER);
		UUID secondReporter = account(Role.NORMAL_USER);
		UUID question = sql.queryForObject("""
				insert into questions (author_id, title, body) values (?, 'Test question', 'Test body') returning id
				""", UUID.class, author);
		UUID comment = sql.queryForObject("""
				insert into comments (author_id, question_id, content) values (?, ?, 'Test comment') returning id
				""", UUID.class, commenter, question);
		UUID firstReport = report(firstReporter, "QUESTION", question);
		UUID secondReport = report(secondReporter, "QUESTION", question);
		UUID commentReport = report(firstReporter, "COMMENT", comment);

		// Reject a single report's delivery on this private test database.
		sql.execute("alter table notifications add constraint test_block_root_notice check (event_id <> '"
				+ firstReport + "'::uuid) not valid");
		try {
			removeQuestion(admin, question);
		}
		finally {
			sql.execute("alter table notifications drop constraint test_block_root_notice");
		}

		assertThat(sql.queryForObject("select status from questions where id = ?", String.class, question))
			.isEqualTo("DELETED");
		assertThat(sql.queryForObject("select status from comments where id = ?", String.class, comment))
			.isEqualTo("DELETED");
		assertThat(sql.queryForList("""
				select id from reports where target_id in (?, ?) and status = 'RESOLVED' and handled_by = ?
				""", UUID.class, question, comment, admin)).containsExactlyInAnyOrder(firstReport, secondReport, commentReport);
		assertThat(sql.queryForList("""
				select target_id from audit_logs where action = 'REPORT_RESOLVED' and target_id in (?, ?, ?)
				""", UUID.class, firstReport, secondReport, commentReport))
			.containsExactlyInAnyOrder(firstReport, secondReport, commentReport);
		assertThat(notices(question)).extracting(row -> row.get("event_id"))
			.containsExactlyInAnyOrder(question, secondReport);
		assertThat(notices(comment)).hasSize(2);

		var emitted = recorded.stream(ReportsResolvedByDeletion.class).toList();
		assertThat(emitted).extracting(ReportsResolvedByDeletion::targetId).containsExactlyInAnyOrder(question, comment);
		assertThat(emitted).allMatch(event -> event.cause() == ReportsResolvedByDeletion.Cause.ADMIN_REMOVED);
		sql.update("update notifications set status = 'READ', read_at = now() where event_id = ?", secondReport);
		var healthyDelivery = sql.queryForMap("select id, status, read_at from notifications where event_id = ?", secondReport);
		transactions.executeWithoutResult(tx -> emitted.forEach(publisher::publishEvent));
		assertThat(sql.queryForMap("select id, status, read_at from notifications where event_id = ?", secondReport))
			.isEqualTo(healthyDelivery);

		assertDeliveries(question, author, Map.of(firstReport, firstReporter, secondReport, secondReporter));
		assertDeliveries(comment, commenter, Map.of(commentReport, firstReporter));

		sql.update("update notifications set status = 'READ', read_at = now() where event_id = ?", firstReport);
		var rootBeforeReplay = notices(question);
		var commentBeforeReplay = notices(comment);
		transactions.executeWithoutResult(tx -> emitted.forEach(publisher::publishEvent));
		assertThat(notices(question)).isEqualTo(rootBeforeReplay);
		assertThat(notices(comment)).isEqualTo(commentBeforeReplay);
	}

	@Test
	void removalSkipsTheActingAdminForHistoricalContentOrReports() throws Exception {
		UUID admin = sql.queryForList("select id from accounts where role = 'ADMIN'", UUID.class)
			.stream().findFirst().orElseGet(() -> account(Role.ADMIN));
		UUID member = account(Role.NORMAL_USER);
		UUID question = sql.queryForObject("""
				insert into questions (author_id, title, body) values (?, 'Historical question', 'Body') returning id
				""", UUID.class, admin);
		UUID comment = sql.queryForObject("""
				insert into comments (author_id, question_id, content) values (?, ?, 'Historical comment') returning id
				""", UUID.class, member, question);
		UUID questionReport = report(member, "QUESTION", question);
		report(admin, "COMMENT", comment);

		removeQuestion(admin, question);

		assertThat(notices(question)).singleElement().satisfies(row -> assertThat(row)
			.containsEntry("recipient_id", member).containsEntry("event_id", questionReport)
			.containsEntry("type", "REPORT_RESOLVED").containsEntry("actor_id", null));
		assertThat(notices(comment)).singleElement().satisfies(row -> assertThat(row)
			.containsEntry("recipient_id", member).containsEntry("event_id", comment)
			.containsEntry("type", "REPORT_AGAINST_YOU_RESOLVED").containsEntry("actor_id", null));
	}

	private void removeQuestion(UUID admin, UUID question) throws Exception {
		mvc.perform(post("/api/v1/admin/content-removals")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issueAccessToken(admin, Role.ADMIN, "ACTIVE").token())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"contentType":"QUESTION","contentId":"%s","reason":"Test removal"}
						""".formatted(question)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELETED"));
	}

	private void assertDeliveries(UUID target, UUID owner, Map<UUID, UUID> reportersByReport) {
		var rows = notices(target);
		assertThat(rows).hasSize(reportersByReport.size() + 1);
		assertThat(rows).allSatisfy(row -> {
			assertThat(row).containsEntry("actor_id", null);
			assertThat((String) row.get("summary")).containsIgnoringCase("quản trị viên");
		});
		assertThat(rows).filteredOn(row -> "REPORT_AGAINST_YOU_RESOLVED".equals(row.get("type"))).singleElement()
			.satisfies(row -> assertThat(row).containsEntry("event_id", target).containsEntry("recipient_id", owner));
		reportersByReport.forEach((report, reporter) ->
			assertThat(rows).filteredOn(row -> report.equals(row.get("event_id"))).singleElement().satisfies(row ->
				assertThat(row).containsEntry("type", "REPORT_RESOLVED").containsEntry("recipient_id", reporter)));
	}

	private List<Map<String, Object>> notices(UUID target) {
		return sql.queryForList("""
				select id, event_id, recipient_id, actor_id, type, summary, status, read_at
				from notifications where related_id = ? order by id
				""", target);
	}

	private UUID report(UUID reporter, String type, UUID target) {
		return sql.queryForObject("""
				insert into reports (reporter_id, target_type, target_id, reason)
				values (?, ?, ?, 'Synthetic reason') returning id
				""", UUID.class, reporter, type, target);
	}

	private UUID account(Role role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Removal test member', 'unused-test-hash', true, ?)
				""", id, id + "@example.test", "rm." + id, role.name());
		return id;
	}
}
