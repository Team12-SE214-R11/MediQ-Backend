package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Testcontainers
class CommentIntegrationTest {

	private static final String API = "/api/v1/comments";

	// The report test commits immutable revisions and audit rows to exercise AFTER_COMMIT delivery.
	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private JsonMapper json;
	@Autowired
	private JwtTokenProvider tokens;

	@Test
	void notifiesOnlyTheQuestionOrImmediateParentAuthorAndSkipsSelfReplies() throws Exception {
		UUID author = account(Role.NORMAL_USER);
		UUID commenter = account(Role.NORMAL_USER);
		UUID responder = account(Role.VERIFIED_DOCTOR);
		UUID question = question(author);
		UUID parent = createRootComment(question, commenter, "Private comment text");
		UUID reply = addReply(parent, responder, Role.VERIFIED_DOCTOR);
		UUID selfReply = addReply(parent, commenter, Role.NORMAL_USER);

		assertCommentNotification(parent, "COMMENT_ON_QUESTION", commenter, author, "QUESTION", question);
		assertCommentNotification(reply, "REPLY_TO_COMMENT", responder, commenter, "COMMENT", parent);
		assertThat(sql.queryForList("select id from notifications where event_id = ?", UUID.class, selfReply))
			.isEmpty();
	}

	@Test
	void traversesEachReplyLevelAndSoftDeletesOnlyTheOwnedBranch() throws Exception {
		UUID author = account(Role.NORMAL_USER);
		UUID responder = account(Role.VERIFIED_DOCTOR);
		UUID admin = admin();
		UUID rootId = question(author);
		String rootBody = rootBody(rootId, "  Root comment  ");
		mvc.perform(post(API).with(as(admin, Role.ADMIN))
				.contentType(MediaType.APPLICATION_JSON).content(rootBody))
			.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		MvcResult first = mvc.perform(post(API).with(as(author, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content(rootBody))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.content").value("Root comment"))
			.andExpect(jsonPath("$.parentCommentId").isEmpty())
			.andExpect(jsonPath("$.author.id").value(author.toString()))
			.andReturn();
		UUID parent = commentId(first);
		UUID reply = addReply(parent, responder, Role.VERIFIED_DOCTOR);
		UUID grandchild = addReply(reply, author, Role.NORMAL_USER);
		UUID sibling = createRootComment(rootId, author, "Sibling root");
		assertThat(notificationCount(parent, "COMMENT_ON_QUESTION", author)).isZero();
		assertCommentNotification(reply, "REPLY_TO_COMMENT", responder, author, "COMMENT", parent);
		assertCommentNotification(grandchild, "REPLY_TO_COMMENT", author, responder, "COMMENT", reply);

		// Both roots may share createdAt inside this transaction; the ID tie breaker must continue correctly.
		JsonNode firstPage = body(mvc.perform(get(API).param("rootType", "QUESTION")
				.param("rootId", rootId.toString()).param("size", "1").with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.hasMore").value(true))
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].myVote").value("NONE")).andReturn());
		JsonNode secondPage = body(mvc.perform(get(API).param("rootType", "QUESTION")
				.param("rootId", rootId.toString()).param("size", "1")
				.param("cursor", firstPage.path("nextCursor").asText()).with(as(author, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.hasMore").value(false))
			.andExpect(jsonPath("$.items.length()").value(1)).andReturn());
		assertThat(rootIdFromPage(firstPage)).isEqualTo(rootId);
		assertThat(rootIdFromPage(secondPage)).isEqualTo(rootId);
		assertThat(pageCommentId(firstPage)).isNotEqualTo(pageCommentId(secondPage));

		mvc.perform(get(API + "/{id}/replies", parent).with(as(author, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].id").value(reply.toString()))
			.andExpect(jsonPath("$.items[0].replyCount").value(1));
		mvc.perform(get(API + "/{id}/replies", reply).with(as(author, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(grandchild.toString()));

		mvc.perform(delete(API + "/{id}", parent).with(as(responder, Role.VERIFIED_DOCTOR)))
			.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_OWNER"));
		mvc.perform(delete(API + "/{id}", parent).with(as(author, Role.NORMAL_USER)))
			.andExpect(status().isNoContent());
		assertThat(sql.queryForList("select delete_reason from comments where id in (?, ?) order by id", String.class,
				reply, grandchild)).containsExactly("CASCADE_FROM_PARENT", "CASCADE_FROM_PARENT");
		mvc.perform(get(API).param("rootType", "QUESTION").param("rootId", rootId.toString())
				.with(as(author, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].id").value(sibling.toString()));
		mvc.perform(get(API + "/{id}/replies", parent).with(as(author, Role.NORMAL_USER)))
			.andExpect(status().isNotFound());
	}

	@Test
	void keepsArticleRootOnRepliesAndHidesTheThreadAfterArticleDeletion() throws Exception {
		UUID articleAuthor = account(Role.VERIFIED_DOCTOR);
		UUID reader = account(Role.NORMAL_USER);
		UUID article = UUID.randomUUID();
		sql.update("insert into articles (id, author_id, title, body) values (?, ?, 'Article', 'Body')", article,
				articleAuthor);
		String request = """
				{"rootType":"ARTICLE","rootId":"%s","content":"Article comment"}
				""".formatted(article);
		UUID parent = commentId(mvc.perform(post(API).with(as(reader, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content(request))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.rootType").value("ARTICLE")).andReturn());
		UUID reply = addReply(parent, articleAuthor, Role.VERIFIED_DOCTOR);
		assertCommentNotification(parent, "COMMENT_ON_ARTICLE", reader, articleAuthor, "ARTICLE", article);
		assertCommentNotification(reply, "REPLY_TO_COMMENT", articleAuthor, reader, "COMMENT", parent);
		assertThat(sql.queryForObject("""
				select count(*) from comments where root_type = 'ARTICLE' and root_id = ? and deleted_at is null
				""", Long.class, article)).isEqualTo(2);
		mvc.perform(get(API + "/{id}/replies", parent).with(as(reader, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(reply.toString()))
			.andExpect(jsonPath("$.items[0].rootId").value(article.toString()));

		sql.update("""
				update articles set status = 'DELETED', delete_reason = 'USER_DELETED', deleted_at = now() where id = ?
				""", article);
		mvc.perform(get(API).param("rootType", "ARTICLE").param("rootId", article.toString())
				.with(as(reader, Role.NORMAL_USER)))
			.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		mvc.perform(get(API + "/{id}/replies", parent).with(as(reader, Role.NORMAL_USER)))
			.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void claimsImagesAndRecordsEachRevisionEvenWhenOnlyAttachmentsChange() throws Exception {
		UUID author = account(Role.NORMAL_USER);
		UUID reader = account(Role.NORMAL_USER);
		UUID question = question(author);
		UUID original = pendingImage(author);
		UUID replacement = pendingImage(author);
		String content = "Comment with image";
		MvcResult created = mvc.perform(post(API).with(as(author, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"rootType":"QUESTION","rootId":"%s","content":"%s","imageIds":["%s"]}
						""".formatted(question, content, original)))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.images[0].imageId").value(original.toString()))
			.andReturn();
		UUID id = commentId(created);
		String edit = """
				{"content":"%s","imageIds":["%s"]}
				""".formatted(content, replacement);
		mvc.perform(put(API + "/{id}", id).with(as(reader, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content(edit))
			.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_OWNER"));
		mvc.perform(put(API + "/{id}", id).with(as(author, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content(edit))
			.andExpect(status().isOk()).andExpect(jsonPath("$.images[0].imageId").value(replacement.toString()))
			.andExpect(jsonPath("$.edited").value(true)).andExpect(jsonPath("$.updatedAt").isNotEmpty());

		assertThat(imageStatus(original)).isEqualTo("DETACHED");
		assertThat(imageStatus(replacement)).isEqualTo("CONFIRMED");
		assertThat(sql.queryForList("""
				select image_ids[1] from revisions where content_type = 'COMMENT' and content_id = ? order by number
				""", UUID.class, id)).containsExactly(original, replacement);
	}

	@Test
	void rejectsParentInRootCreationAndAdditionalReplyFields() throws Exception {
		UUID author = account(Role.NORMAL_USER);
		UUID question = question(author);
		UUID parent = createRootComment(question, author, "Parent");
		mvc.perform(post(API).with(as(author, Role.NORMAL_USER)).contentType(MediaType.APPLICATION_JSON).content("""
				{"rootType":"QUESTION","rootId":"%s","content":"Wrong route","parentCommentId":"%s"}
				""".formatted(question, parent)))
			.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("parentCommentId"));
		mvc.perform(post(API + "/{id}/replies", parent).with(as(author, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"content":"Cannot pick a different root","rootId":"%s"}
						""".formatted(question)))
			.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("rootId"));
	}

	@Test
	void rejectsNoncanonicalUuidInRootIdAndImageIds() throws Exception {
		UUID author = account(Role.NORMAL_USER);
		UUID question = question(author);
		String base64Uuid = "AAAAAAAAAAAAAAAAAAAAAA==";
		mvc.perform(post(API).with(as(author, Role.NORMAL_USER)).contentType(MediaType.APPLICATION_JSON).content("""
				{"rootType":"QUESTION","rootId":"%s","content":"Invalid root ID"}
				""".formatted(base64Uuid)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("rootId"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
		mvc.perform(post(API).with(as(author, Role.NORMAL_USER)).contentType(MediaType.APPLICATION_JSON).content("""
				{"rootType":"QUESTION","rootId":"%s","content":"Invalid image ID","imageIds":["%s"]}
				""".formatted(question, base64Uuid)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("imageIds[0]"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
	}

	@Test
	void namesEachUnusableImageByItsPositionOnCreateReplyAndEdit() throws Exception {
		UUID author = account(Role.NORMAL_USER);
		UUID someoneElse = account(Role.NORMAL_USER);
		UUID question = question(author);
		UUID own = pendingImage(author);
		UUID foreign = pendingImage(someoneElse);
		UUID unknown = UUID.randomUUID();

		// Positions 0 and 1 are unusable, position 2 is fine: both are named, the usable one is not.
		mvc.perform(post(API).with(as(author, Role.NORMAL_USER)).contentType(MediaType.APPLICATION_JSON).content("""
				{"rootType":"QUESTION","rootId":"%s","content":"Bad images","imageIds":["%s","%s","%s"]}
				""".formatted(question, foreign, unknown, own)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors.length()").value(2))
			.andExpect(jsonPath("$.errors[0].field").value("imageIds[0]"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_IMAGE_ID"))
			.andExpect(jsonPath("$.errors[1].field").value("imageIds[1]"));
		assertThat(imageStatus(own)).isEqualTo("PENDING");

		UUID comment = createRootComment(question, author, "Valid root");
		mvc.perform(post(API + "/" + comment + "/replies").with(as(author, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"content":"Bad reply image","imageIds":["%s"]}
					""".formatted(unknown)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("imageIds[0]"));
		mvc.perform(put(API + "/" + comment).with(as(author, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"content":"Edited","imageIds":["%s","%s"]}
					""".formatted(own, foreign)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors.length()").value(1))
			.andExpect(jsonPath("$.errors[0].field").value("imageIds[1]"));
		assertThat(imageStatus(own)).isEqualTo("PENDING");
	}

	@Test
	void keepsOnlyAttachedInlineImagesAndDetachesWhenEditOmitsImageIds() throws Exception {
		UUID author = account(Role.NORMAL_USER);
		UUID question = question(author);
		UUID image = pendingImage(author);
		String markdown = "Nội dung **giữ nguyên** ![Ảnh nội bộ](/media/content/" + image
				+ "/display.png) ![Ảnh ngoài](https://example.test/tracker.png)";
		MvcResult created = mvc.perform(post(API).with(as(author, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"rootType":"QUESTION","rootId":"%s","content":"%s","imageIds":["%s"]}
						""".formatted(question, markdown, image)))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.edited").value(false)).andReturn();
		UUID id = commentId(created);
		String content = body(created).path("content").asText();
		assertThat(content).contains("**giữ nguyên**", image.toString()).doesNotContain("example.test");
		assertThat(sql.queryForObject("select body_snapshot from revisions where content_id = ?", String.class, id))
			.isEqualTo(content);

		mvc.perform(put(API + "/{id}", id).with(as(author, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Cập nhật nội dung\"}"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.images").isEmpty());
		assertThat(imageStatus(image)).isEqualTo("DETACHED");
	}

	@Test
	void deletingCommentAuditsEachOpenReportAndNotifiesOnlyAfterCommit() throws Exception {
		UUID owner = account(Role.NORMAL_USER);
		UUID reporter = account(Role.NORMAL_USER);
		UUID otherReporter = account(Role.NORMAL_USER);
		UUID deletedReporter = account(Role.NORMAL_USER);
		UUID question = question(owner);
		UUID parent = createRootComment(question, owner, "Reported comment");
		UUID reply = addReply(parent, owner, Role.NORMAL_USER);
		UUID selected = report(reporter, parent);
		UUID pending = report(otherReporter, parent);
		UUID removed = report(deletedReporter, parent);
		UUID cascaded = report(reporter, reply);
		sql.update("update accounts set status = 'DELETED' where id = ?", deletedReporter);
		sql.update("update reports set status = 'REVIEWING', reviewed_at = now() where id = ?", selected);

		mvc.perform(delete(API + "/{id}", parent).with(as(owner, Role.NORMAL_USER)))
			.andExpect(status().isNoContent());

		assertThat(sql.queryForList("""
				select id from reports where target_id = ? and status = 'RESOLVED'
				  and reviewed_at is not null and handled_by is null
				""", UUID.class, parent)).containsExactlyInAnyOrder(selected, pending, removed);
		assertThat(sql.queryForList("""
				select target_id from audit_logs where actor_id is null and action = 'REPORT_RESOLVED'
				  and target_type = 'REPORT' and target_id in (?, ?, ?, ?)
				""", UUID.class, selected, pending, removed, cascaded)).containsExactlyInAnyOrder(selected, pending, removed);
		assertThat(sql.queryForObject("select status from reports where id = ?", String.class, cascaded))
			.isEqualTo("PENDING");
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ?", Long.class, parent))
			.isZero();

		TestTransaction.flagForCommit();
		TestTransaction.end();

		assertThat(notificationCount(selected, "REPORT_RESOLVED", reporter)).isEqualTo(1);
		assertThat(notificationCount(pending, "REPORT_RESOLVED", otherReporter)).isEqualTo(1);
		assertThat(notificationCount(removed, "REPORT_RESOLVED", deletedReporter)).isZero();
		assertThat(notificationCount(parent, "REPORT_AGAINST_YOU_RESOLVED", owner)).isEqualTo(1);
		assertThat(sql.queryForObject("""
				select count(*) from notifications where related_type = 'COMMENT' and related_id = ?
				""", Long.class, parent)).isEqualTo(3);
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ? and actor_id is not null",
				Long.class, parent)).isZero();
		assertThat(sql.queryForObject("select count(*) from notifications where event_id = ?", Long.class, cascaded))
			.isZero();

		String inbox = "/api/v1/notifications";
		var ownerInbox = mvc.perform(get(inbox).with(as(owner, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].type").value("REPORT_AGAINST_YOU_RESOLVED"))
			.andExpect(jsonPath("$.items[0].target.targetId").value(parent.toString()))
			.andExpect(jsonPath("$.items[0].target.rootId").value(question.toString()))
			.andExpect(jsonPath("$.items[0].target.contentAvailable").value(false))
			.andReturn().getResponse().getContentAsString();
		assertThat(ownerInbox).doesNotContain(reporter.toString(), otherReporter.toString(), "Example reason");
		mvc.perform(get(inbox).with(as(reporter, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].type").value("REPORT_RESOLVED"))
			.andExpect(jsonPath("$.items[0].target.contentAvailable").value(false));
	}

	@Test
	void returnsAnonymizedAuthorForCommentKeptAfterAccountDeletion() throws Exception {
		UUID author = account(Role.VERIFIED_DOCTOR);
		UUID reader = account(Role.NORMAL_USER);
		UUID question = question(reader);
		UUID parent = createRootComment(question, reader, "Root");
		UUID comment = addReply(parent, author, Role.VERIFIED_DOCTOR);
		sql.update("update accounts set status = 'DELETED' where id = ?", author);

		mvc.perform(get(API + "/{id}/replies", parent).with(as(reader, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(comment.toString()))
			.andExpect(jsonPath("$.items[0].author.id").value(author.toString()))
			.andExpect(jsonPath("$.items[0].author.username").value("deleted_user"))
			.andExpect(jsonPath("$.items[0].author.displayName").value("Deleted MediQ user"))
			.andExpect(jsonPath("$.items[0].author.avatarUrl").isEmpty())
			.andExpect(jsonPath("$.items[0].author.verifiedDoctor").value(false));
	}

	private UUID createRootComment(UUID rootId, UUID author, String content) throws Exception {
		return commentId(mvc.perform(post(API).with(as(author, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON).content(rootBody(rootId, content)))
			.andExpect(status().isCreated()).andReturn());
	}

	private UUID addReply(UUID parent, UUID author, Role role) throws Exception {
		return commentId(mvc.perform(post(API + "/{id}/replies", parent)
				.with(as(author, role)).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Reply\"}"))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.parentCommentId").value(parent.toString()))
			.andReturn());
	}

	private String rootBody(UUID rootId, String content) {
		return """
				{"rootType":"QUESTION","rootId":"%s","content":"%s"}
				""".formatted(rootId, content);
	}

	private UUID account(Role role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Comment test member', 'unused-test-hash', true, ?)
				""", id, id + "@example.test", "comment." + id, role.name());
		return id;
	}

	private UUID admin() {
		return sql.queryForList("select id from accounts where role = ?", UUID.class, Role.ADMIN.name())
			.stream().findFirst().orElseGet(() -> account(Role.ADMIN));
	}

	private UUID question(UUID author) {
		UUID id = UUID.randomUUID();
		sql.update("insert into questions (id, author_id, title, body) values (?, ?, 'Question', 'Body')", id, author);
		return id;
	}

	private UUID pendingImage(UUID uploader) {
		UUID id = UUID.randomUUID();
		String prefix = "content/" + id + "/";
		sql.update("""
				insert into images (id, uploader_id, original_key, display_key, thumbnail_key, mime_type, size_bytes)
				values (?, ?, ?, ?, ?, 'image/png', 1)
				""", id, uploader, prefix + "original.png", prefix + "display.png", prefix + "thumbnail.png");
		return id;
	}

	private String imageStatus(UUID image) {
		return sql.queryForObject("select status from images where id = ?", String.class, image);
	}

	private UUID report(UUID reporter, UUID comment) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into reports (id, reporter_id, target_type, target_id, reason)
				values (?, ?, 'COMMENT', ?, 'Example reason')
				""", id, reporter, comment);
		return id;
	}

	private void assertCommentNotification(UUID eventId, String type, UUID actor, UUID recipient, String relatedType,
			UUID relatedId) {
		// Query by event alone so a second delivery to the root author also fails the assertion.
		var row = sql.queryForMap("""
				select type, actor_id, recipient_id, related_type, related_id, status, read_at, title, summary
				from notifications where event_id = ?
				""", eventId);
		assertThat(row).containsEntry("type", type)
			.containsEntry("actor_id", actor).containsEntry("recipient_id", recipient)
			.containsEntry("related_type", relatedType).containsEntry("related_id", relatedId)
			.containsEntry("status", "UNREAD").containsEntry("read_at", null);
		String content = sql.queryForObject("select content from comments where id = ?", String.class, eventId);
		for (String field : new String[] { "title", "summary" }) {
			assertThat((String) row.get(field)).isNotBlank()
				.doesNotContain("Comment test member", "comment." + actor, content);
		}
	}

	private long notificationCount(UUID eventId, String type, UUID recipient) {
		return sql.queryForObject("""
				select count(*) from notifications where event_id = ? and type = ? and recipient_id = ?
				""", Long.class, eventId, type, recipient);
	}

	private UUID commentId(MvcResult response) throws Exception {
		return UUID.fromString(body(response).path("id").asText());
	}

	private JsonNode body(MvcResult response) throws Exception {
		return json.readTree(response.getResponse().getContentAsByteArray());
	}

	private static UUID pageCommentId(JsonNode page) {
		return UUID.fromString(page.path("items").path(0).path("id").asText());
	}

	private static UUID rootIdFromPage(JsonNode page) {
		return UUID.fromString(page.path("items").path(0).path("rootId").asText());
	}

	private RequestPostProcessor as(UUID account, Role role) {
		String token = tokens.issueAccessToken(account, role, "ACTIVE").token();
		return request -> {
			request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
			return request;
		};
	}

}
