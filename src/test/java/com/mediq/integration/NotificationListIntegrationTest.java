package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.mediq.notification.CommentCreatedEvent;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class NotificationListIntegrationTest {

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private JwtTokenProvider tokens;
	@Autowired
	private JsonMapper json;
	@Autowired
	private ApplicationEventPublisher events;

	private UUID recipient;
	private String bearer;

	@BeforeEach
	void signIn() {
		recipient = account("Inbox owner");
		bearer = "Bearer " + tokens.issueAccessToken(recipient, Role.NORMAL_USER, "ACTIVE").token();
	}

	@Test
	void pagesOnlyTheCallersInboxAcrossTimestampTiesAndFiltersWithoutMarkingRead() throws Exception {
		UUID other = account("Other recipient");
		// now() is stable in this transaction. PostgreSQL compares the tied UUIDs as unsigned bytes.
		UUID high = UUID.fromString("f1000000-0000-4000-8000-000000000001");
		UUID low = UUID.fromString("01000000-0000-4000-8000-000000000002");
		UUID oldest = UUID.randomUUID();
		sql.update("""
				insert into notifications (id, recipient_id, event_id, type, title, summary, related_type, related_id, created_at)
				select id, owner_id, gen_random_uuid(), 'REPORT_CREATED', 'Report', 'Received', 'ACCOUNT', ?, created_at
				from (values (?, ?, now()), (?, ?, now()), (?, ?, now() - interval '1 minute'),
				             (gen_random_uuid(), ?, now() + interval '1 minute')) as n(id, owner_id, created_at)
				""", other, high, recipient, low, recipient, oldest, recipient, other);
		sql.update("update notifications set status = 'READ', read_at = now() where id = ?", high);

		byte[] first = mvc.perform(list().param("size", "1"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.size").value(1))
			.andExpect(jsonPath("$.items[*].id", contains(high.toString())))
			.andExpect(jsonPath("$.items[0].status").value("READ"))
			.andExpect(jsonPath("$.items[0].readAt").isNotEmpty())
			.andExpect(jsonPath("$.hasMore").value(true)).andReturn().getResponse().getContentAsByteArray();
		String cursor = json.readTree(first).path("nextCursor").asText();
		mvc.perform(list().param("status", "ALL").param("cursor", cursor))
			.andExpect(status().isOk()).andExpect(jsonPath("$.size").value(20))
			.andExpect(jsonPath("$.items[*].id", contains(low.toString(), oldest.toString())))
			.andExpect(jsonPath("$.hasMore").value(false)).andExpect(jsonPath("$.nextCursor").value(nullValue()));
		mvc.perform(list().param("status", "UNREAD"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[*].id", contains(low.toString(), oldest.toString())))
			.andExpect(jsonPath("$.items[0].status").value("UNREAD"))
			.andExpect(jsonPath("$.items[0].readAt").value(nullValue()));
		assertThat(sql.queryForObject("select count(*) from notifications where recipient_id = ? and status = 'UNREAD'",
				Integer.class, recipient)).isEqualTo(2);
	}

	@Test
	void resolvesReplyParentAndCurrentActorNameAndRetainsTheNoticeAfterDeletion() throws Exception {
		UUID actor = account("Original name");
		UUID root = UUID.randomUUID();
		UUID parent = UUID.randomUUID();
		sql.update("insert into questions (id, author_id, title, body) values (?, ?, 'Question', 'Body')", root, actor);
		sql.update("insert into comments (id, author_id, question_id, content) values (?, ?, ?, 'Parent')",
				parent, recipient, root);
		events.publishEvent(new CommentCreatedEvent(UUID.randomUUID(), actor, recipient,
				NotificationRelatedType.COMMENT, parent));
		sql.update("update accounts set display_name = 'Current name' where id = ?", actor);

		mvc.perform(list()).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].type").value("COMMENT_REPLY"))
			.andExpect(jsonPath("$.items[0].summary", containsString("Current name")))
			.andExpect(jsonPath("$.items[0].target.targetType").value("COMMENT"))
			.andExpect(jsonPath("$.items[0].target.targetId").value(parent.toString()))
			.andExpect(jsonPath("$.items[0].target.rootType").value("QUESTION"))
			.andExpect(jsonPath("$.items[0].target.rootId").value(root.toString()))
			.andExpect(jsonPath("$.items[0].target.contentAvailable").value(true));

		sql.update("update accounts set status = 'DELETED' where id = ?", actor);
		sql.update("update questions set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED' where id = ?",
				root);
		mvc.perform(list()).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].summary", containsString("Deleted MediQ user")))
			.andExpect(jsonPath("$.items[0].target.contentAvailable").value(false));
	}

	@Test
	void mapsOnlyTheApplicantsVerificationToAnAvailableTarget() throws Exception {
		UUID verification = rejectedVerification(recipient);
		notification("VERIFICATION_REJECTED", null, "DOCTOR_VERIFICATION", verification);
		mvc.perform(list()).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].target.targetType").value("VERIFICATION"))
			.andExpect(jsonPath("$.items[0].target.targetId").value(verification.toString()))
			.andExpect(jsonPath("$.items[0].target.rootType").value(nullValue()))
			.andExpect(jsonPath("$.items[0].target.rootId").value(nullValue()))
			.andExpect(jsonPath("$.items[0].target.contentAvailable").value(true));

		// A stale link must not allow navigation to another applicant's private request.
		sql.update("update notifications set related_id = ? where recipient_id = ?",
				rejectedVerification(account("Other applicant")), recipient);
		mvc.perform(list()).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].target.contentAvailable").value(false));
	}

	@Test
	void hidesReporterIdentityAndKeepsNoticesForMissingTargets() throws Exception {
		UUID reporter = account("Private reporter");
		UUID missing = UUID.randomUUID();
		notification("REPORT_AGAINST_YOU_RESOLVED", reporter, "ARTICLE", missing);
		var response = mvc.perform(list()).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].type").value("REPORT_AGAINST_YOU_RESOLVED"))
			.andExpect(jsonPath("$.items[0].target.targetId").value(missing.toString()))
			.andExpect(jsonPath("$.items[0].target.contentAvailable").value(false))
			.andExpect(jsonPath("$.items[0].actorId").doesNotHaveJsonPath())
			.andExpect(jsonPath("$.items[0].recipientId").doesNotHaveJsonPath())
			.andExpect(jsonPath("$.items[0].eventId").doesNotHaveJsonPath())
			.andReturn().getResponse();
		assertThat(response.getContentAsString()).doesNotContain(reporter.toString(), "Private reporter");
	}

	@ParameterizedTest
	@CsvSource({ "status,READ", "size,0", "size,21", "cursor,not-a-cursor!" })
	void rejectsInvalidListParameters(String field, String value) throws Exception {
		mvc.perform(list().param(field, value)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value(field));
	}

	private MockHttpServletRequestBuilder list() {
		return get("/api/v1/notifications").header(HttpHeaders.AUTHORIZATION, bearer);
	}

	private UUID account(String name) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified)
				values (?, ?, ?, ?, 'unused-test-hash', true)
				""", id, id + "@example.test", "inbox." + id, name);
		return id;
	}

	private UUID rejectedVerification(UUID owner) {
		return sql.queryForObject("""
				insert into doctor_verifications (account_id, type, status, license_number, specialty, professional_title,
					workplace, practice_start_year, consented_at, consent_version, decided_at, rejection_reason)
				values (?, 'NEW', 'REJECTED', 'TEST-123', 'Test', 'Doctor', 'Clinic', 2020, now(), 'v1', now(), 'Reason')
				returning id
				""", UUID.class, owner);
	}

	private void notification(String type, UUID actor, String targetType, UUID targetId) {
		sql.update("""
				insert into notifications (recipient_id, actor_id, event_id, type, title, summary, related_type, related_id)
				values (?, ?, gen_random_uuid(), ?, 'Notification', 'Summary', ?, ?)
				""", recipient, actor, type, targetType, targetId);
	}
}
