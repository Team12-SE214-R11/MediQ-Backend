package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.mediq.content.ContentRootService.RootType;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BookmarkIntegrationTest {

	private static final String PATH = "/api/v1/bookmarks";
	private static final Instant SAVED_AT = Instant.parse("2026-11-18T09:15:00Z");
	private static final UUID OLDER_TIE_ID = UUID.fromString("0f6b0958-790e-45cc-87d2-ace62d7877c1");
	private static final UUID NEWER_TIE_ID = UUID.fromString("fa3648c2-fc82-4a8d-97f8-98e7d51f60ae");

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private JwtTokenProvider tokens;
	@Autowired
	private JsonMapper json;

	@Test
	void repeatSavePreservesTimestampAndDeletedTargetCanBeRemoved() throws Exception {
		UUID account = createAccount(Role.NORMAL_USER);
		UUID article = insertTarget(RootType.ARTICLE, createAccount(Role.VERIFIED_DOCTOR), "Current article");
		String token = bearer(account, Role.NORMAL_USER);
		mvc.perform(toggle(token, RootType.ARTICLE, article, true)).andExpect(status().isOk())
			.andExpect(jsonPath("$.targetType").value("ARTICLE"))
			.andExpect(jsonPath("$.targetId").value(article.toString()))
			.andExpect(jsonPath("$.bookmarked").value(true))
			.andExpect(jsonPath("$.bookmarkedAt").isNotEmpty());

		sql.update("update bookmarks set created_at = ? where account_id = ? and target_id = ?",
				OffsetDateTime.ofInstant(SAVED_AT, ZoneOffset.UTC), account, article);
		mvc.perform(toggle(token, RootType.ARTICLE, article, true)).andExpect(status().isOk())
			.andExpect(jsonPath("$.bookmarkedAt").value(SAVED_AT.toString()));
		assertThat(sql.queryForObject("select count(*) from bookmarks where account_id = ?", Long.class, account))
			.isEqualTo(1L);

		softDelete(RootType.ARTICLE, article);
		mvc.perform(toggle(token, RootType.ARTICLE, article, true)).andExpect(status().isNotFound());
		mvc.perform(toggle(token, RootType.ARTICLE, article, false)).andExpect(status().isOk())
			.andExpect(jsonPath("$.bookmarked").value(false))
			.andExpect(jsonPath("$.bookmarkedAt").hasJsonPath())
			.andExpect(jsonPath("$.bookmarkedAt").value(nullValue()));
		mvc.perform(toggle(token, RootType.ARTICLE, article, false)).andExpect(status().isOk());
		mvc.perform(toggle(token, RootType.ARTICLE, UUID.randomUUID(), false)).andExpect(status().isNotFound());
		assertThat(sql.queryForObject("select count(*) from bookmarks where account_id = ?", Long.class, account))
			.isZero();
	}

	@Test
	void cursorOnlyPagesCallersBookmarksAndRedactsDeletedContent() throws Exception {
		UUID account = createAccount(Role.VERIFIED_DOCTOR);
		UUID other = createAccount(Role.NORMAL_USER);
		UUID article = insertTarget(RootType.ARTICLE, account, "Current article");
		UUID question = insertTarget(RootType.QUESTION, other, "Old title to redact");
		UUID unrelated = insertTarget(RootType.QUESTION, other, "Unrelated question");
		insertBookmark(OLDER_TIE_ID, account, RootType.QUESTION, question, SAVED_AT);
		insertBookmark(NEWER_TIE_ID, account, RootType.ARTICLE, article, SAVED_AT);
		insertBookmark(UUID.randomUUID(), other, RootType.QUESTION, unrelated, SAVED_AT.plusSeconds(60));
		softDelete(RootType.QUESTION, question);

		String token = bearer(account, Role.VERIFIED_DOCTOR);
		byte[] firstPage = mvc.perform(get(PATH).param("size", "1").header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.size").value(1))
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].targetId").value(article.toString()))
			.andExpect(jsonPath("$.items[0].contentAvailable").value(true))
			.andExpect(jsonPath("$.items[0].title").value("Current article"))
			.andExpect(jsonPath("$.items[0].author.id").value(account.toString()))
			.andExpect(jsonPath("$.hasMore").value(true))
			.andReturn().getResponse().getContentAsByteArray();
		String nextCursor = json.readTree(firstPage).path("nextCursor").asText();
		mvc.perform(get(PATH).param("size", "1").param("cursor", nextCursor).header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].targetId").value(question.toString()))
			.andExpect(jsonPath("$.items[0].contentAvailable").value(false))
			.andExpect(jsonPath("$.items[0].title").value("[Nội dung đã bị xoá]"))
			.andExpect(jsonPath("$.items[0].author").hasJsonPath())
			.andExpect(jsonPath("$.items[0].author").value(nullValue()))
			.andExpect(jsonPath("$.items[0].bookmarkedAt").value(SAVED_AT.toString()))
			.andExpect(jsonPath("$.hasMore").value(false))
			.andExpect(jsonPath("$.nextCursor").value(nullValue()));
	}

	@Test
	void requiresMemberAccessAndRejectsInvalidBookmarkInput() throws Exception {
		UUID member = createAccount(Role.NORMAL_USER);
		UUID admin = findOrCreateAdmin();
		String memberToken = bearer(member, Role.NORMAL_USER);
		String adminToken = bearer(admin, Role.ADMIN);
		UUID targetId = UUID.randomUUID();
		mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
		mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, adminToken)).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		mvc.perform(toggle(adminToken, RootType.QUESTION, targetId, true)).andExpect(status().isForbidden());

		mvc.perform(get(PATH).param("cursor", "invalid!").header(HttpHeaders.AUTHORIZATION, memberToken))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("cursor"));
		mvc.perform(get(PATH).param("size", "21").header(HttpHeaders.AUTHORIZATION, memberToken))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));
		mvc.perform(putJson(memberToken, """
				{"targetType":"QUESTION","targetId":"%s","bookmarked":true,"accountId":"%s"}
				""".formatted(targetId, admin))).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("accountId"));
		mvc.perform(putJson(memberToken, """
				{"targetType":"COMMENT","targetId":"%s","bookmarked":true}
				""".formatted(targetId))).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
		mvc.perform(putJson(memberToken, """
				{"targetType":1,"targetId":"%s","bookmarked":true}
				""".formatted(targetId))).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("targetType"));
		mvc.perform(putJson(memberToken, """
				{"targetType":"QUESTION","targetId":"%s","bookmarked":"true"}
				""".formatted(targetId))).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("bookmarked"));
		mvc.perform(putJson(memberToken, """
				{"targetType":"QUESTION","targetId":"AAAAAAAAAAAAAAAAAAAAAA==","bookmarked":true}
				""")).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("targetId"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
	}

	private static MockHttpServletRequestBuilder toggle(String token, RootType type, UUID targetId, boolean bookmarked) {
		return putJson(token, """
				{"targetType":"%s","targetId":"%s","bookmarked":%s}
				""".formatted(type.name(), targetId, bookmarked));
	}

	private static MockHttpServletRequestBuilder putJson(String token, String json) {
		return put(PATH).header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(json);
	}

	private String bearer(UUID account, Role role) {
		return "Bearer " + tokens.issueAccessToken(account, role, "ACTIVE").token();
	}

	private UUID findOrCreateAdmin() {
		List<UUID> existing = sql.queryForList(
				"select id from accounts where role = 'ADMIN' and deleted_at is null limit 1", UUID.class);
		return existing.isEmpty() ? createAccount(Role.ADMIN) : existing.getFirst();
	}

	private UUID createAccount(Role role) {
		UUID account = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Bookmark test member', 'fixture-hash', true, ?)
				""", account, account + "@example.test", "bookmark." + account, role.name());
		return account;
	}

	private UUID insertTarget(RootType type, UUID author, String title) {
		UUID target = UUID.randomUUID();
		sql.update("insert into %s (id, author_id, title, body) values (?, ?, ?, 'Body')".formatted(table(type)),
				target, author, title);
		return target;
	}

	private void insertBookmark(UUID id, UUID account, RootType type, UUID target, Instant bookmarkedAt) {
		sql.update("""
				insert into bookmarks (id, account_id, target_type, target_id, created_at) values (?, ?, ?, ?, ?)
				""", id, account, type.name(), target, OffsetDateTime.ofInstant(bookmarkedAt, ZoneOffset.UTC));
	}

	private void softDelete(RootType type, UUID target) {
		sql.update("""
				update %s set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED' where id = ?
				""".formatted(table(type)), target);
	}

	private static String table(RootType type) {
		return switch (type) {
			case QUESTION -> "questions";
			case ARTICLE -> "articles";
		};
	}

}
