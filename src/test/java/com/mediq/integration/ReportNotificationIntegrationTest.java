package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.entity.Report;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.ReportChangedEvent;
import com.mediq.notification.ReportChangedEvent.Change;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class ReportNotificationIntegrationTest {

	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private ReportRepository reports;
	@Autowired
	private ApplicationEventPublisher events;

	@Test
	void acknowledgesSubmissionOnceAsTheSystemWithoutCopyingTheReason() {
		UUID owner = account();
		UUID reporter = account();
		Report report = reports.saveAndFlush(new Report(reporter, Report.TargetType.ACCOUNT, owner, "Private reason"));
		reports.save(report);

		var row = sql.queryForMap("select * from notifications where related_id = ?", owner);
		assertThat(row).containsEntry("type", "REPORT_CREATED").containsEntry("event_id", report.getId())
			.containsEntry("recipient_id", reporter).containsEntry("actor_id", null)
			.containsEntry("related_type", "ACCOUNT").containsEntry("status", "UNREAD").containsEntry("read_at", null);
		assertThat(row.get("title") + " " + row.get("summary")).doesNotContain(report.getReason());
	}

	@Test
	void retriesPreserveReadStateAndANewRejectionAfterReopenIsDelivered() {
		UUID owner = account();
		UUID reporter = account();
		UUID admin = admin();
		UUID report = UUID.randomUUID();
		UUID first = audit(report, admin, Change.REJECTED);
		events.publishEvent(decision(Change.REJECTED, report, first, admin, reporter, owner));
		sql.update("update notifications set status = 'READ', read_at = now() where event_id = ?", first);
		events.publishEvent(decision(Change.REJECTED, report, first, admin, reporter, owner));

		UUID reopen = audit(report, admin, Change.REOPENED);
		events.publishEvent(decision(Change.REOPENED, report, reopen, admin, reporter, owner));
		events.publishEvent(decision(Change.REOPENED, report, reopen, admin, reporter, owner));
		UUID second = audit(report, admin, Change.REJECTED);
		events.publishEvent(decision(Change.REJECTED, report, second, admin, reporter, owner));
		assertThat(sql.queryForList("select event_id from notifications where related_id = ?", UUID.class, owner))
			.containsExactlyInAnyOrder(first, reopen, second);

		assertThat(sql.queryForList("select type from notifications where related_id = ?", String.class, owner))
			.containsExactlyInAnyOrder("REPORT_REJECTED", "REPORT_REOPENED", "REPORT_REJECTED");
		assertThat(sql.queryForList("select distinct recipient_id from notifications where related_id = ?",
				UUID.class, owner)).containsExactly(reporter);
		assertThat(sql.queryForObject("select status from notifications where event_id = ?", String.class,
				first)).isEqualTo("READ");
	}

	@Test
	void missingTargetOwnerDoesNotSuppressTheReportersResult() {
		UUID reporter = account();
		UUID eventId = UUID.randomUUID();
		events.publishEvent(new ReportChangedEvent(Change.RESOLVED, eventId, null, admin(), reporter, null,
				NotificationRelatedType.COMMENT, UUID.randomUUID()));

		assertThat(sql.queryForMap("select type, recipient_id from notifications where event_id = ?", eventId))
			.containsEntry("type", "REPORT_RESOLVED").containsEntry("recipient_id", reporter);
	}

	@Test
	void resolutionNotifiesBothPartiesOnceAndKeepsTheReporterAnonymous() {
		UUID owner = account();
		UUID reporter = account();
		UUID report = UUID.randomUUID();
		UUID admin = admin();
		var resolution = decision(Change.RESOLVED, report, audit(report, admin, Change.RESOLVED), admin, reporter, owner);
		events.publishEvent(resolution);
		events.publishEvent(resolution);

		var rows = sql.queryForList("select * from notifications where event_id = ? order by type", report);
		assertThat(rows).hasSize(2);
		assertThat(rows.getFirst()).containsEntry("type", "REPORT_AGAINST_YOU_RESOLVED")
			.containsEntry("actor_id", null).containsEntry("recipient_id", owner);
		assertThat(rows.getFirst().toString()).doesNotContain(reporter.toString());
		assertThat(rows.getLast()).containsEntry("type", "REPORT_RESOLVED")
			.containsEntry("actor_id", resolution.actorId()).containsEntry("recipient_id", reporter);
	}

	private UUID audit(UUID report, UUID admin, Change change) {
		return sql.queryForObject("""
				insert into audit_logs (actor_id, action, target_type, target_id)
				values (?, ?, 'REPORT', ?) returning id
				""", UUID.class, admin, "REPORT_" + change.name(), report);
	}

	private ReportChangedEvent decision(Change change, UUID report, UUID auditId, UUID admin, UUID reporter, UUID owner) {
		return new ReportChangedEvent(change, report, auditId, admin, reporter, owner,
				NotificationRelatedType.ACCOUNT, owner);
	}

	private UUID admin() {
		return sql.queryForList("select id from accounts where role = 'ADMIN'", UUID.class)
			.stream().findFirst().orElseGet(() -> {
				UUID id = account();
				sql.update("update accounts set role = 'ADMIN' where id = ?", id);
				return id;
			});
	}

	private UUID account() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "report." + id);
		return id;
	}
}
