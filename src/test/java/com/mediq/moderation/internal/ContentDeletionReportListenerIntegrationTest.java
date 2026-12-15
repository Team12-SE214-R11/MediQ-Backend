package com.mediq.moderation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.UUID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mediq.audit.AuditLogService;
import com.mediq.content.ContentDeletedEvent;
import com.mediq.content.entity.DeleteReason;
import com.mediq.content.entity.Revision;
import com.mediq.notification.NotificationService;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.ReportsResolvedByDeletion;
import com.mediq.notification.ReportsResolvedByDeletion.ResolvedReport;
import com.mediq.notification.internal.NotificationEventListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The rollback rules for reports closed by a content deletion (decision of the moderation owner on PR #47):
 * closing the reports and the audit rows share the delete transaction, so a failure there undoes the deletion; the
 * notifications are written after the commit in a transaction of their own, so a failure there is logged and the
 * deletion stands.
 *
 * <p>The AFTER_COMMIT listener only fires on a real commit, so these tests do not run inside the usual rolled-back
 * test transaction. Every test works on rows with random ids, so nothing needs cleaning up.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Import({ ContentDeletionReportListener.class, ContentDeletionReportListenerIntegrationTest.Config.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class ContentDeletionReportListenerIntegrationTest {

	@TestConfiguration
	@ComponentScan(basePackageClasses = NotificationService.class)
	static class Config {

		@Bean
		JdbcClient jdbcClient(JdbcTemplate jdbcTemplate) {
			return JdbcClient.create(jdbcTemplate);
		}

	}

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private JdbcTemplate sql;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ApplicationEventPublisher events;

	@MockitoBean
	private AuditLogService auditLog;

	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

	private Logger notificationLogger;

	@BeforeEach
	void captureLogs() {
		notificationLogger = (Logger) LoggerFactory.getLogger(NotificationEventListener.class);
		logs.start();
		notificationLogger.addAppender(logs);
	}

	@AfterEach
	void releaseLogs() {
		notificationLogger.detachAppender(logs);
		logs.stop();
	}

	@Test
	void openReportsAreResolvedAndEachPartyIsToldOnce() {
		UUID owner = insertAccount();
		UUID reporterA = insertAccount();
		UUID reporterB = insertAccount();
		UUID questionId = insertQuestion(owner);
		insertReport(reporterA, questionId, "PENDING");
		insertReport(reporterB, questionId, "REVIEWING");

		deleteQuestionAs(owner, questionId);

		assertThat(sql.queryForList("select status from reports where target_id = ?", String.class, questionId))
			.containsOnly("RESOLVED");
		assertThat(sql.queryForObject(
				"select count(*) from reports where target_id = ? and handled_by is null and reviewed_at is not null",
				Integer.class, questionId)).isEqualTo(2);
		assertThat(sql.queryForObject(
				"select count(*) from notifications where type = 'REPORT_RESOLVED' and related_id = ?",
				Integer.class, questionId)).isEqualTo(2);
		assertThat(sql.queryForObject("""
				select count(*) from notifications
				where type = 'REPORT_AGAINST_YOU_RESOLVED' and recipient_id = ? and actor_id is null
				""", Integer.class, owner)).isEqualTo(1);
		verify(auditLog, times(2)).record(isNull(), eq("REPORT_RESOLVED"), eq("REPORT"),
				any(UUID.class));
		assertThat(logs.list).noneMatch(event -> event.getLevel() == Level.ERROR);
	}

	@Test
	void adminRemovalOfAQuestionAndItsCommentsNotifiesEachPartyAfterCommitAndSurvivesReplay() {
		UUID questionOwner = insertAccount();
		UUID commentOwner = insertAccount();
		UUID questionReporter = insertAccount();
		UUID commentReporter = insertAccount();
		UUID question = insertQuestion(questionOwner);
		UUID comment = UUID.randomUUID();
		UUID questionReport = UUID.randomUUID();
		UUID commentReport = UUID.randomUUID();

		var root = ReportsResolvedByDeletion.adminRemoved(NotificationRelatedType.QUESTION, question, questionOwner,
				List.of(new ResolvedReport(questionReport, questionReporter)));
		var cascaded = ReportsResolvedByDeletion.adminRemoved(NotificationRelatedType.COMMENT, comment, commentOwner,
				List.of(new ResolvedReport(commentReport, commentReporter)));
		var tx = new TransactionTemplate(transactionManager);
		tx.executeWithoutResult(status -> {
			events.publishEvent(root);
			events.publishEvent(cascaded);
			assertThat(sql.queryForObject("select count(*) from notifications where related_id in (?, ?)",
					Integer.class, question, comment)).isZero();
		});

		assertAdminRemovalNotices(root, questionReport, questionReporter);
		assertAdminRemovalNotices(cascaded, commentReport, commentReporter);
		String delivered = "select id, status, read_at from notifications where related_id in (?, ?) order by id";
		sql.update("update notifications set status = 'READ', read_at = now() where event_id = ?", commentReport);
		var beforeReplay = sql.queryForList(delivered, question, comment);
		tx.executeWithoutResult(status -> {
			events.publishEvent(root);
			events.publishEvent(cascaded);
		});
		assertThat(sql.queryForList(delivered, question, comment)).isEqualTo(beforeReplay);
	}

	private void assertAdminRemovalNotices(ReportsResolvedByDeletion event, UUID reportId, UUID reporter) {
		var rows = sql.queryForList("""
				select type, recipient_id, event_id, actor_id, related_type, status, read_at, title, summary
				from notifications where related_id = ? order by type
				""", event.targetId());
		assertThat(rows).hasSize(2);
		assertThat(rows.getFirst()).containsEntry("type", "REPORT_AGAINST_YOU_RESOLVED")
			.containsEntry("recipient_id", event.ownerId()).containsEntry("event_id", event.targetId())
			.containsEntry("actor_id", null);
		assertThat(rows.getLast()).containsEntry("type", "REPORT_RESOLVED")
			.containsEntry("recipient_id", reporter).containsEntry("event_id", reportId);
		assertThat(rows).allSatisfy(row -> {
			assertThat(row).containsEntry("related_type", event.targetType().name())
				.containsEntry("status", "UNREAD").containsEntry("read_at", null);
			assertThat(row.get("title") + " " + row.get("summary")).containsIgnoringCase("quản trị")
				.doesNotContain("chủ sở hữu", "Synthetic user", reporter.toString());
		});
	}

	@Test
	void preservesReadNotificationsWrittenWithThePr47Ids() {
		UUID owner = insertAccount();
		UUID reporter = insertAccount();
		UUID question = insertQuestion(owner);
		insertReport(reporter, question, "PENDING");

		// Reproduce both records the PR #47 writer would have delivered for the same deletion.
		sql.update("""
				insert into notifications (event_id, recipient_id, type, title, summary, related_type, related_id)
				select id, reporter_id, 'REPORT_RESOLVED', 'Report', 'Closed', 'QUESTION', target_id
				from reports where target_id = ?
				""", question);
		sql.update("""
				insert into notifications (event_id, recipient_id, type, title, summary, related_type, related_id)
				values (?, ?, 'REPORT_AGAINST_YOU_RESOLVED', 'Report', 'Closed', 'QUESTION', ?)
				""", question, owner, question);
		sql.update("update notifications set status = 'READ', read_at = now() where related_id = ?", question);
		String delivered = "select id, recipient_id, status, read_at from notifications where related_id = ? order by id";
		var before = sql.queryForList(delivered, question);
		assertThat(before).hasSize(2);

		deleteQuestionAs(owner, question);

		assertThat(sql.queryForList(delivered, question)).isEqualTo(before);
		assertThat(logs.list).noneMatch(event -> event.getLevel() == Level.ERROR);
	}

	@Test
	void aReporterWhoDeletedTheirAccountIsNotNotifiedButTheOthersAre() {
		UUID owner = insertAccount();
		UUID activeReporter = insertAccount();
		UUID deletedReporter = insertAccount();
		UUID questionId = insertQuestion(owner);
		insertReport(activeReporter, questionId, "PENDING");
		insertReport(deletedReporter, questionId, "PENDING");
		markAccountDeleted(deletedReporter);

		deleteQuestionAs(owner, questionId);

		assertThat(sql.queryForObject("select count(*) from notifications where recipient_id = ?", Integer.class,
				deletedReporter)).isZero();
		assertThat(sql.queryForObject(
				"select count(*) from notifications where type = 'REPORT_RESOLVED' and recipient_id = ?",
				Integer.class, activeReporter)).isEqualTo(1);
		assertThat(sql.queryForObject(
				"select count(*) from notifications where type = 'REPORT_AGAINST_YOU_RESOLVED' and recipient_id = ?",
				Integer.class, owner)).isEqualTo(1);
		assertThat(logs.list).noneMatch(event -> event.getLevel() == Level.ERROR);
	}

	@Test
	void anOwnerWhoDeletedTheirAccountIsNotNotifiedButTheReporterIs() {
		UUID owner = insertAccount();
		UUID reporter = insertAccount();
		UUID questionId = insertQuestion(owner);
		insertReport(reporter, questionId, "PENDING");
		markAccountDeleted(owner);

		deleteQuestionAs(owner, questionId);

		assertThat(sql.queryForObject("select count(*) from notifications where recipient_id = ?", Integer.class,
				owner)).isZero();
		assertThat(sql.queryForObject(
				"select count(*) from notifications where type = 'REPORT_RESOLVED' and recipient_id = ?",
				Integer.class, reporter)).isEqualTo(1);
		assertThat(logs.list).noneMatch(event -> event.getLevel() == Level.ERROR);
	}

	@Test
	void anAdminRemovalOrAContentWithoutOpenReportsChangesNothing() {
		UUID owner = insertAccount();
		UUID questionId = insertQuestion(owner);
		insertReport(insertAccount(), questionId, "PENDING");

		publishInTransaction(new ContentDeletedEvent(Revision.ContentType.QUESTION, questionId, owner,
				DeleteReason.ADMIN_REMOVED));
		assertThat(sql.queryForObject("select status from reports where target_id = ?", String.class, questionId))
			.isEqualTo("PENDING");

		publishInTransaction(new ContentDeletedEvent(Revision.ContentType.ARTICLE, UUID.randomUUID(), owner,
				DeleteReason.USER_DELETED));
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ?", Integer.class,
				questionId)).isZero();
		verifyNoInteractions(auditLog);
	}

	@Test
	void aFailedNotificationLeavesTheDeletionReportsAndAuditInPlaceAndIsLogged() {
		UUID realOwner = insertAccount();
		UUID reporter = insertAccount();
		UUID questionId = insertQuestion(realOwner);
		insertReport(reporter, questionId, "PENDING");
		// The missing owner sorts after the reporter. Its FK failure must roll back the first insert too.
		UUID unknownOwner = new UUID(-1L, -1L);

		deleteQuestionAs(unknownOwner, questionId);

		assertThat(sql.queryForObject("select status from questions where id = ?", String.class, questionId))
			.isEqualTo("DELETED");
		assertThat(sql.queryForObject("select status from reports where target_id = ?", String.class, questionId))
			.isEqualTo("RESOLVED");
		verify(auditLog).record(isNull(), eq("REPORT_RESOLVED"), eq("REPORT"), any(UUID.class));
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ?", Integer.class,
				questionId)).isZero();
		assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.ERROR).hasSize(1).first().satisfies(event -> {
			assertThat(event.getFormattedMessage()).contains(questionId.toString());
			// Database exceptions can include the failed row and must not be written to the log.
			assertThat(event.getThrowableProxy()).isNull();
			// Ids only: the report reason and the question text never reach the log.
			assertThat(event.getFormattedMessage()).doesNotContain("Nội dung sai sự thật").doesNotContain("Đau bụng");
		});
	}

	@Test
	void aFailedAuditRollsBackTheDeletionAndTheClosedReports() {
		UUID owner = insertAccount();
		UUID questionId = insertQuestion(owner);
		insertReport(insertAccount(), questionId, "PENDING");
		insertReport(insertAccount(), questionId, "REVIEWING");
		// The first audit row is written, the second fails: everything done so far must be undone.
		doNothing().doThrow(new IllegalStateException("audit down"))
			.when(auditLog)
			.record(any(), eq("REPORT_RESOLVED"), eq("REPORT"), any(UUID.class));

		assertThatThrownBy(() -> deleteQuestionAs(owner, questionId)).hasMessageContaining("audit down");

		assertThat(sql.queryForObject("select status from questions where id = ?", String.class, questionId))
			.isEqualTo("ACTIVE");
		assertThat(sql.queryForList("select status from reports where target_id = ? order by created_at, id",
				String.class, questionId)).containsExactlyInAnyOrder("PENDING", "REVIEWING");
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ?", Integer.class,
				questionId)).isZero();
		assertThat(logs.list).noneMatch(event -> event.getLevel() == Level.ERROR);
	}

	/** Does what {@code QuestionServiceImpl.delete} does: soft-delete, then publish the event, in one transaction. */
	private void deleteQuestionAs(UUID actorId, UUID questionId) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			sql.update("""
					update questions set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED'
					where id = ?
					""", questionId);
			events.publishEvent(new ContentDeletedEvent(Revision.ContentType.QUESTION, questionId, actorId,
					DeleteReason.USER_DELETED));
		});
	}

	private void publishInTransaction(ContentDeletedEvent event) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> events.publishEvent(event));
	}

	private UUID insertAccount() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "fixture." + id);
		return id;
	}

	/** Same shape as an account after deletion (BR-25, BR-27): scrubbed credentials and {@code deleted_at} set. */
	private void markAccountDeleted(UUID id) {
		sql.update("""
				update accounts
				set status = 'DELETED', deleted_at = now(), email = null, password_hash = null,
				    display_name = 'Deleted MediQ user'
				where id = ?
				""", id);
	}

	private UUID insertQuestion(UUID authorId) {
		UUID id = UUID.randomUUID();
		sql.update("insert into questions (id, author_id, title, body) values (?, ?, 'Đau bụng', 'Nội dung')", id,
				authorId);
		return id;
	}

	private void insertReport(UUID reporterId, UUID targetId, String status) {
		sql.update("""
				insert into reports (reporter_id, target_type, target_id, reason, status, reviewed_at)
				values (?, 'QUESTION', ?, 'Nội dung sai sự thật', ?, case when ? = 'PENDING' then null else now() end)
				""", reporterId, targetId, status, status);
	}

}
