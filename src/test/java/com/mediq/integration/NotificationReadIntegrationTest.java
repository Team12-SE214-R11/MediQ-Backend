package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class NotificationReadIntegrationTest {

	private static final String API = "/api/v1/notifications";
	private static final String READ = API + "/{notificationId}/read";

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private JwtTokenProvider tokens;
	@Autowired
	private JsonMapper json;

	@Test
	void markingOneReadPreservesTheFirstTimestampAndOnlyDecrementsTheCallersCountOnce() throws Exception {
		UUID member = account(Role.NORMAL_USER);
		String token = bearer(member, Role.NORMAL_USER);
		UUID id = notification(member);
		notification(member);
		notification(account(Role.VERIFIED_DOCTOR));

		assertUnreadCount(token, 2);
		Instant firstRead = markRead(token, id);
		assertThat(storedReadAt(id)).isEqualTo(firstRead);
		assertThat(markRead(token, id)).isEqualTo(firstRead);
		assertUnreadCount(token, 1);
	}

	@Test
	void markingAllReadsBeyondOnePageAndLeavesOldTimestampsAndOtherInboxesUntouched() throws Exception {
		UUID doctor = account(Role.VERIFIED_DOCTOR);
		String token = bearer(doctor, Role.VERIFIED_DOCTOR);
		UUID alreadyRead = notification(doctor);
		Instant original = markRead(token, alreadyRead);
		UUID other = account(Role.NORMAL_USER);
		notification(other);
		sql.update("""
				insert into notifications (recipient_id, event_id, type, title, summary)
				select ?, gen_random_uuid(), 'REPORT_CREATED', 'Report', 'Received' from generate_series(1, 23)
				""", doctor);

		assertUnreadCount(token, 23);
		Instant readAt = markAllRead(token, 23);
		assertUnreadCount(token, 0);
		markAllRead(token, 0);
		assertThat(sql.queryForObject("""
				select count(*) from notifications
				where recipient_id = ? and id <> ? and status = 'READ' and read_at = ?
				""", Integer.class, doctor, alreadyRead, readAt.atOffset(ZoneOffset.UTC))).isEqualTo(23);
		assertThat(storedReadAt(alreadyRead)).isEqualTo(original);
		assertUnreadCount(bearer(other, Role.NORMAL_USER), 1);
	}

	@Test
	void unknownAndForeignNotificationsBothReturnNotFoundWithoutChangingTheOwnersCount() throws Exception {
		UUID owner = account(Role.NORMAL_USER);
		UUID foreign = notification(owner);
		String token = bearer(account(Role.NORMAL_USER), Role.NORMAL_USER);
		for (UUID id : List.of(foreign, UUID.randomUUID())) {
			mvc.perform(patch(READ, id).header(HttpHeaders.AUTHORIZATION, token))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		}
		assertUnreadCount(bearer(owner, Role.NORMAL_USER), 1);

		for (String malformed : List.of("invalid-uuid", "1-1-1-1-1")) {
			mvc.perform(patch(READ, malformed).header(HttpHeaders.AUTHORIZATION, token))
				.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("notificationId"))
				.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
		}
	}

	@Test
	void everyNotificationRouteRejectsAnonymousAndAdminRequests() throws Exception {
		UUID admin = sql.queryForList("select id from accounts where role = 'ADMIN'", UUID.class)
			.stream().findFirst().orElseGet(() -> account(Role.ADMIN));
		String token = bearer(admin, Role.ADMIN);
		for (var request : List.of(get(API), get(API + "/unread-count"), patch(READ, UUID.randomUUID()),
				post(API + "/read-all"))) {
			mvc.perform(request).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
			mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		}
	}

	private void assertUnreadCount(String token, int expected) throws Exception {
		mvc.perform(get(API + "/unread-count").header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(expected));
	}

	private Instant markRead(String token, UUID id) throws Exception {
		return readAt(mvc.perform(patch(READ, id).header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()))
			.andExpect(jsonPath("$.status").value("READ")).andReturn());
	}

	private Instant markAllRead(String token, int expected) throws Exception {
		return readAt(mvc.perform(post(API + "/read-all").header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isOk()).andExpect(jsonPath("$.updatedCount").value(expected)).andReturn());
	}

	private Instant readAt(MvcResult result) {
		return Instant.parse(json.readTree(result.getResponse().getContentAsByteArray()).path("readAt").asText());
	}

	private Instant storedReadAt(UUID id) {
		return sql.queryForObject("select read_at from notifications where id = ? and status = 'READ'",
				OffsetDateTime.class, id).toInstant();
	}

	private String bearer(UUID account, Role role) {
		return "Bearer " + tokens.issueAccessToken(account, role, "ACTIVE").token();
	}

	private UUID account(Role role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Notification test member', 'unused-test-hash', true, ?)
				""", id, id + "@example.test", "read." + id, role.name());
		return id;
	}

	private UUID notification(UUID recipient) {
		return sql.queryForObject("""
				insert into notifications (recipient_id, event_id, type, title, summary)
				values (?, gen_random_uuid(), 'REPORT_CREATED', 'Report', 'Received') returning id
				""", UUID.class, recipient);
	}
}
