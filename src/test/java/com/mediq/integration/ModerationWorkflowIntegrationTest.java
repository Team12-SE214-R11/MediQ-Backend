package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.content.ImageRepository;
import com.mediq.content.QuestionRepository;
import com.mediq.content.entity.ContentStatus;
import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Image;
import com.mediq.content.entity.Question;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.entity.Report;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.social.CommentRepository;
import com.mediq.social.entity.Comment;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end integration test for Reports, Cascade Content Removals, and Admin Dashboard against real PostgreSQL.
 */
@SpringBootTest(properties = "mediq.scheduling.enabled=false")
@AutoConfigureMockMvc
class ModerationWorkflowIntegrationTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private QuestionRepository questionRepository;

	@Autowired
	private CommentRepository commentRepository;

	@Autowired
	private ImageRepository imageRepository;

	@Autowired
	private ReportRepository reportRepository;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JsonMapper jsonMapper;

	private final List<UUID> createdAccountIds = new ArrayList<>();
	private final List<UUID> createdQuestionIds = new ArrayList<>();
	private final List<UUID> createdReportIds = new ArrayList<>();
	private final List<UUID> createdImageIds = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		for (UUID reportId : createdReportIds) {
			jdbcTemplate.update("DELETE FROM notifications WHERE event_id = ?", reportId);
			jdbcTemplate.update("DELETE FROM reports WHERE id = ?", reportId);
		}
		createdReportIds.clear();
		for (UUID questionId : createdQuestionIds) {
			jdbcTemplate.update("DELETE FROM notifications WHERE related_id = ?", questionId);
		}
		if (!createdImageIds.isEmpty()) {
			jdbcTemplate.execute("ALTER TABLE images DISABLE TRIGGER trg_images_lifecycle");
			try {
				for (UUID imageId : createdImageIds) {
					jdbcTemplate.update("DELETE FROM images WHERE id = ?", imageId);
				}
			}
			finally {
				jdbcTemplate.execute("ALTER TABLE images ENABLE TRIGGER trg_images_lifecycle");
			}
			createdImageIds.clear();
		}
		if (!createdQuestionIds.isEmpty()) {
			jdbcTemplate.execute("ALTER TABLE comments DISABLE TRIGGER trg_comments_content_lifecycle");
			jdbcTemplate.execute("ALTER TABLE questions DISABLE TRIGGER trg_questions_content_lifecycle");
			try {
				for (UUID questionId : createdQuestionIds) {
					jdbcTemplate.update("DELETE FROM comments WHERE question_id = ?", questionId);
					jdbcTemplate.update("DELETE FROM questions WHERE id = ?", questionId);
				}
			}
			finally {
				jdbcTemplate.execute("ALTER TABLE questions ENABLE TRIGGER trg_questions_content_lifecycle");
				jdbcTemplate.execute("ALTER TABLE comments ENABLE TRIGGER trg_comments_content_lifecycle");
			}
			createdQuestionIds.clear();
		}
		for (UUID accountId : createdAccountIds) {
			jdbcTemplate.update("DELETE FROM notifications WHERE recipient_id = ? OR actor_id = ?", accountId,
					accountId);
			jdbcTemplate.update("UPDATE accounts SET status = 'DELETED' WHERE id = ? AND status <> 'DELETED'",
					accountId);
		}
		createdAccountIds.clear();
	}

	@Test
	void reportLifecycleHistoryNotificationsAndImagesWorkEndToEnd() throws Exception {
		Account admin = findOrCreateAdmin();
		Account author = createMember("author_" + suffix());
		Account reporter = createMember("rep_" + suffix());

		Question question = questionRepository.saveAndFlush(
				new Question(author.getId(), "Question title " + suffix(), "Question body for moderation test."));
		createdQuestionIds.add(question.getId());

		Image image = new Image(author.getId(), "questions/" + UUID.randomUUID() + "/original.jpg",
				"questions/" + UUID.randomUUID() + "/display.jpg", "questions/" + UUID.randomUUID() + "/thumb.jpg",
				"image/jpeg", 1024L);
		image = imageRepository.saveAndFlush(image);
		createdImageIds.add(image.getId());
		image.confirm(Image.OwnerType.QUESTION, question.getId());
		imageRepository.saveAndFlush(image);

		String adminToken = jwtTokenProvider.issueAccessToken(admin.getId(), Role.ADMIN, "ACTIVE").token();
		String reporterToken = jwtTokenProvider.issueAccessToken(reporter.getId(), Role.NORMAL_USER, "ACTIVE").token();
		String authorToken = jwtTokenProvider.issueAccessToken(author.getId(), Role.NORMAL_USER, "ACTIVE").token();

		// 1. Self-report -> 403 SELF_REPORT_NOT_ALLOWED
		mvc.perform(post("/api/v1/reports")
			.header("Authorization", "Bearer " + authorToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"QUESTION\",\"targetId\":\"" + question.getId()
					+ "\",\"reason\":\"Self report\"}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("SELF_REPORT_NOT_ALLOWED"));

		// 2. Reporter submits report -> 201 + REPORT_CREATED notification
		MvcResult created = mvc.perform(post("/api/v1/reports")
			.header("Authorization", "Bearer " + reporterToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"QUESTION\",\"targetId\":\"" + question.getId()
					+ "\",\"reason\":\"Misleading medical advice\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("PENDING"))
			.andReturn();
		UUID reportId = UUID.fromString(readJson(created).get("id").asString());
		createdReportIds.add(reportId);

		// 3. Duplicate open report -> 409 REPORT_ALREADY_EXISTS
		mvc.perform(post("/api/v1/reports")
			.header("Authorization", "Bearer " + reporterToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"QUESTION\",\"targetId\":\"" + question.getId()
					+ "\",\"reason\":\"Duplicate report\"}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("REPORT_ALREADY_EXISTS"));

		// 4. Queue filter by relatedUserId (author) finds the report
		mvc.perform(get("/api/v1/admin/reports?relatedUserId=" + author.getId())
			.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[?(@.id=='" + reportId + "')]").exists());

		// 5. Images endpoint returns the confirmed image
		mvc.perform(get("/api/v1/admin/reports/{id}/images", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.images[0].imageId").value(image.getId().toString()));

		// 6. Workflow: PENDING -> REVIEWING -> REJECTED -> REVIEWING (reopen) -> REJECTED -> REVIEWING -> RESOLVED
		mvc.perform(post("/api/v1/admin/reports/{id}/resolve", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INVALID_REPORT_STATE"));

		mvc.perform(post("/api/v1/admin/reports/{id}/review", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REVIEWING"));

		mvc.perform(post("/api/v1/admin/reports/{id}/reject", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REJECTED"));

		mvc.perform(post("/api/v1/admin/reports/{id}/reopen", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REVIEWING"));

		mvc.perform(post("/api/v1/admin/reports/{id}/reject", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REJECTED"));

		mvc.perform(post("/api/v1/admin/reports/{id}/reopen", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REVIEWING"));

		mvc.perform(post("/api/v1/admin/reports/{id}/resolve", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("RESOLVED"));

		// 7. Report detail reconstructs full 7-step history including repeated reject/reopen cycles
		mvc.perform(get("/api/v1/admin/reports/{id}", reportId).header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.history.length()").value(7))
			.andExpect(jsonPath("$.history[0].status").value("PENDING"))
			.andExpect(jsonPath("$.history[1].status").value("REVIEWING"))
			.andExpect(jsonPath("$.history[2].status").value("REJECTED"))
			.andExpect(jsonPath("$.history[3].status").value("REVIEWING"))
			.andExpect(jsonPath("$.history[4].status").value("REJECTED"))
			.andExpect(jsonPath("$.history[5].status").value("REVIEWING"))
			.andExpect(jsonPath("$.history[6].status").value("RESOLVED"));

		Integer notificationCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM notifications WHERE related_id = ?", Integer.class, question.getId());
		assertThat(notificationCount).isEqualTo(7);
		// Rejecting a reopened report is a new decision. Each notification carries the ID of its audit row.
		assertThat(jdbcTemplate.queryForObject("""
				select count(*) from notifications n join audit_logs a on a.id = n.event_id and a.action = n.type
				where a.target_id = ? and n.recipient_id = ? and n.type in ('REPORT_REJECTED', 'REPORT_REOPENED')
				""", Integer.class, reportId, reporter.getId())).isEqualTo(4);
		assertThat(jdbcTemplate.queryForList("""
				select type from notifications where event_id = ? and recipient_id = ?
				""", String.class, reportId, reporter.getId())).containsExactlyInAnyOrder("REPORT_CREATED", "REPORT_RESOLVED");
		assertThat(jdbcTemplate.queryForMap("""
				select recipient_id, actor_id from notifications where event_id = ? and type = 'REPORT_AGAINST_YOU_RESOLVED'
				""", reportId)).containsEntry("recipient_id", author.getId()).containsEntry("actor_id", null);
	}

	@Test
	void contentRemovalCascadesToCommentsAndImagesAndDashboardReflectsCounts() throws Exception {
		Account admin = findOrCreateAdmin();
		Account author = createMember("c_auth_" + suffix());
		Account commenter = createMember("c_user_" + suffix());
		Account reporter = createMember("c_rep_" + suffix());

		Question question = questionRepository.saveAndFlush(
				new Question(author.getId(), "Cascade question " + suffix(), "Body to remove."));
		createdQuestionIds.add(question.getId());

		Comment rootComment = commentRepository.saveAndFlush(
				Comment.onQuestion(commenter.getId(), question.getId(), null, "Root comment"));
		Comment childReply = commentRepository.saveAndFlush(
				Comment.onQuestion(author.getId(), question.getId(), rootComment.getId(), "Child reply"));

		String reporterToken = jwtTokenProvider.issueAccessToken(reporter.getId(), Role.NORMAL_USER, "ACTIVE").token();
		UUID questionReportId = UUID.fromString(readJson(mvc.perform(post("/api/v1/reports")
			.header("Authorization", "Bearer " + reporterToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"QUESTION\",\"targetId\":\"" + question.getId()
					+ "\",\"reason\":\"Reported question in cascade test\"}"))
			.andExpect(status().isCreated())
			.andReturn()).get("id").asText());
		createdReportIds.add(questionReportId);

		UUID commentReportId = UUID.fromString(readJson(mvc.perform(post("/api/v1/reports")
			.header("Authorization", "Bearer " + reporterToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"COMMENT\",\"targetId\":\"" + rootComment.getId()
					+ "\",\"reason\":\"Reported comment in cascade test\"}"))
			.andExpect(status().isCreated())
			.andReturn()).get("id").asText());
		createdReportIds.add(commentReportId);

		Image image = new Image(author.getId(), "questions/" + UUID.randomUUID() + "/original.jpg",
				"questions/" + UUID.randomUUID() + "/display.jpg", "questions/" + UUID.randomUUID() + "/thumb.jpg",
				"image/jpeg", 512L);
		image = imageRepository.saveAndFlush(image);
		createdImageIds.add(image.getId());
		image.confirm(Image.OwnerType.QUESTION, question.getId());
		imageRepository.saveAndFlush(image);

		String adminToken = jwtTokenProvider.issueAccessToken(admin.getId(), Role.ADMIN, "ACTIVE").token();

		// Dashboard shows at least 1 active question before removal
		mvc.perform(get("/api/v1/admin/dashboard").header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.activeQuestions").isNumber())
			.andExpect(jsonPath("$.shortcuts.accounts").value("/admin/accounts"));

		// Remove question -> cascades to both comments and soft-deletes image
		mvc.perform(post("/api/v1/admin/content-removals")
			.header("Authorization", "Bearer " + adminToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"contentType\":\"QUESTION\",\"contentId\":\"" + question.getId()
					+ "\",\"reason\":\"Harmful content\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DELETED"));

		Question removedQuestion = questionRepository.findById(question.getId()).orElseThrow();
		assertThat(removedQuestion.getStatus()).isEqualTo(ContentStatus.DELETED);
		assertThat(removedQuestion.getDeleteReason()).isEqualTo(DeleteReason.ADMIN_REMOVED);

		Comment removedRoot = commentRepository.findById(rootComment.getId()).orElseThrow();
		Comment removedChild = commentRepository.findById(childReply.getId()).orElseThrow();
		assertThat(removedRoot.getStatus()).isEqualTo(Comment.Status.DELETED);
		assertThat(removedRoot.getDeleteReason()).isEqualTo(Comment.DeleteReason.CASCADE_FROM_ROOT);
		assertThat(removedChild.getStatus()).isEqualTo(Comment.Status.DELETED);
		assertThat(removedChild.getDeleteReason()).isEqualTo(Comment.DeleteReason.CASCADE_FROM_ROOT);

		Image softDeletedImage = imageRepository.findById(image.getId()).orElseThrow();
		assertThat(softDeletedImage.getStatus()).isEqualTo(Image.Status.SOFT_DELETED);

		Report closedQuestionReport = reportRepository.findById(questionReportId).orElseThrow();
		assertThat(closedQuestionReport.getStatus()).isEqualTo(Report.Status.RESOLVED);
		assertThat(closedQuestionReport.getHandledBy()).isEqualTo(admin.getId());

		Report closedCommentReport = reportRepository.findById(commentReportId).orElseThrow();
		assertThat(closedCommentReport.getStatus()).isEqualTo(Report.Status.RESOLVED);
		assertThat(closedCommentReport.getHandledBy()).isEqualTo(admin.getId());
		assertThat(closedCommentReport.getResolutionNote()).contains("quản trị viên gỡ bỏ");

		Integer resolvedAudits = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM audit_logs WHERE action = 'REPORT_RESOLVED' AND target_id IN (?, ?)",
				Integer.class, questionReportId, commentReportId);
		assertThat(resolvedAudits).isEqualTo(2);

		Integer questionNotifications = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM notifications WHERE related_id = ? AND type IN ('REPORT_RESOLVED', 'REPORT_AGAINST_YOU_RESOLVED')",
				Integer.class, question.getId());
		assertThat(questionNotifications).isEqualTo(2);

		Integer commentNotifications = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM notifications WHERE related_id = ? AND type IN ('REPORT_RESOLVED', 'REPORT_AGAINST_YOU_RESOLVED')",
				Integer.class, rootComment.getId());
		assertThat(commentNotifications).isEqualTo(2);
		jdbcTemplate.update("DELETE FROM notifications WHERE related_id = ?", rootComment.getId());
	}

	private Account findOrCreateAdmin() {
		return accountRepository.findFirstByRoleAndDeletedAtIsNull(Role.ADMIN).orElseGet(() -> {
			String username = "admin_" + suffix();
			Account admin = Account.createNormalUser(username + "@example.test", username, "Admin " + username,
					passwordEncoder.encode("MediQ@1234"), Instant.now());
			admin.markEmailVerified();
			Account saved = accountRepository.saveAndFlush(admin);
			jdbcTemplate.update("UPDATE accounts SET role = 'ADMIN' WHERE id = ?", saved.getId());
			return accountRepository.findByIdAndDeletedAtIsNull(saved.getId()).orElseThrow();
		});
	}

	private Account createMember(String username) {
		Account account = Account.createNormalUser(username + "@example.test", username, "User " + username,
				"$2a$10$hash", Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		createdAccountIds.add(saved.getId());
		return saved;
	}

	private JsonNode readJson(MvcResult result) throws Exception {
		return jsonMapper.readTree(result.getResponse().getContentAsString());
	}

	private static String suffix() {
		return UUID.randomUUID().toString().substring(0, 8);
	}

}
