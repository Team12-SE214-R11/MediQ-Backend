package com.mediq.integration;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CommentRevisionIntegrationTest {

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private JsonMapper json;
	@Autowired
	private JwtTokenProvider tokens;

	private final UUID author = UUID.randomUUID();
	private final UUID rootId = UUID.randomUUID();
	private String bearer;

	@BeforeEach
	void setUp() {
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Revision author', 'unused-test-hash', true, ?)
				""", author, author + "@example.test", "revision." + author, Role.VERIFIED_DOCTOR.name());
		sql.update("insert into questions (id, author_id, title, body) values (?, ?, 'Question', 'Body')", rootId, author);
		bearer = "Bearer " + tokens.issueAccessToken(author, Role.VERIFIED_DOCTOR, "ACTIVE").token();
	}

	@Test
	void revisionsKeepEachImageOrderAfterReorderingAndDetaching() throws Exception {
		UUID first = pendingImage();
		UUID second = pendingImage();
		UUID comment = createComment("QUESTION", List.of(first, second));

		mvc.perform(put("/api/v1/comments/{id}", comment).header(HttpHeaders.AUTHORIZATION, bearer)
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"content":"Original","imageIds":["%s","%s"]}
						""".formatted(second, first)))
			.andExpect(status().isOk());
		mvc.perform(put("/api/v1/comments/{id}", comment).header(HttpHeaders.AUTHORIZATION, bearer)
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"content":"Edited","imageIds":["%s"]}
						""".formatted(first)))
			.andExpect(status().isOk());

		history(comment).andExpect(status().isOk())
			.andExpect(jsonPath("$.totalItems").value(3))
			.andExpect(jsonPath("$.items[*].revisionNumber").value(contains(3, 2, 1)))
			.andExpect(jsonPath("$.items[*].bodySnapshot").value(contains("Edited", "Original", "Original")))
			.andExpect(jsonPath("$.items[0].targetType").value("COMMENT"))
			.andExpect(jsonPath("$.items[0].targetId").value(comment.toString()))
			.andExpect(jsonPath("$.items[0].editedBy.id").value(author.toString()))
			.andExpect(jsonPath("$.items[0].images[*].imageId").value(contains(first.toString())))
			.andExpect(jsonPath("$.items[1].images[*].imageId").value(contains(second.toString(), first.toString())))
			.andExpect(jsonPath("$.items[2].images[*].imageId").value(contains(first.toString(), second.toString())));
	}

	@Test
	void detailsCountOnlyLiveCommentsAndRepliesAndDeletedBranchesLoseAccessToHistory() throws Exception {
		// The same UUID in both tables makes a missing root_type filter visible.
		sql.update("insert into articles (id, author_id, title, body) values (?, ?, 'Article', 'Body')", rootId, author);
		UUID questionComment = createComment("QUESTION", List.of());
		UUID parent = createComment("ARTICLE", List.of());
		var response = mvc.perform(post("/api/v1/comments/{id}/replies", parent).header(HttpHeaders.AUTHORIZATION, bearer)
				.contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Reply\"}"))
			.andExpect(status().isCreated()).andReturn().getResponse();
		UUID reply = UUID.fromString(json.readTree(response.getContentAsByteArray()).path("id").asText());
		assertCount("articles", 2);
		assertCount("questions", 1);
		history(reply).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].revisionNumber").value(1));

		mvc.perform(delete("/api/v1/comments/{id}", parent).header(HttpHeaders.AUTHORIZATION, bearer))
			.andExpect(status().isNoContent());

		assertCount("articles", 0);
		assertCount("questions", 1);
		history(parent).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		history(reply).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		history(questionComment).andExpect(status().isOk());
	}

	private void assertCount(String resource, int expected) throws Exception {
		mvc.perform(get("/api/v1/{resource}/{id}", resource, rootId).header(HttpHeaders.AUTHORIZATION, bearer))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.commentCount").value(expected))
			.andExpect(jsonPath("$.comments").doesNotHaveJsonPath());
	}

	private ResultActions history(UUID commentId) throws Exception {
		return mvc.perform(get("/api/v1/revisions").header(HttpHeaders.AUTHORIZATION, bearer)
			.param("targetType", "COMMENT").param("targetId", commentId.toString()));
	}

	private UUID createComment(String rootType, List<UUID> imageIds) throws Exception {
		String request = json.writeValueAsString(Map.of("rootType", rootType, "rootId", rootId, "content", "Original",
				"imageIds", imageIds));
		var response = mvc.perform(post("/api/v1/comments").header(HttpHeaders.AUTHORIZATION, bearer)
				.contentType(MediaType.APPLICATION_JSON).content(request))
			.andExpect(status().isCreated()).andReturn().getResponse();
		return UUID.fromString(json.readTree(response.getContentAsByteArray()).path("id").asText());
	}

	private UUID pendingImage() {
		UUID id = UUID.randomUUID();
		String prefix = "content/" + id + "/";
		sql.update("""
				insert into images (id, uploader_id, original_key, display_key, thumbnail_key, mime_type, size_bytes)
				values (?, ?, ?, ?, ?, 'image/png', 1)
				""", id, author, prefix + "original.png", prefix + "display.png", prefix + "thumbnail.png");
		return id;
	}

}
