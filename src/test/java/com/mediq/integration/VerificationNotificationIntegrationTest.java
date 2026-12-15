package com.mediq.integration;

import static com.mediq.verification.VerificationStatus.APPROVED;
import static com.mediq.verification.VerificationStatus.CANCELLED;
import static com.mediq.verification.VerificationStatus.PENDING;
import static com.mediq.verification.VerificationStatus.REJECTED;
import static com.mediq.verification.VerificationStatus.REVOKED;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.HistoryAction;
import com.mediq.verification.VerificationHistoryRepository;
import com.mediq.verification.VerificationType;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.VerificationHistoryEntry;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class VerificationNotificationIntegrationTest {

	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private DoctorVerificationRepository verifications;
	@Autowired
	private VerificationHistoryRepository history;
	@Autowired
	private EntityManager entities;

	private UUID applicant;
	private UUID admin;
	private UUID requestId;

	@BeforeEach
	void setUp() {
		applicant = account(Role.NORMAL_USER);
		// BR-02 allows only one admin, including when the test database has already been seeded.
		admin = sql.queryForList("select id from accounts where role = 'ADMIN'", UUID.class)
			.stream().findFirst().orElseGet(() -> account(Role.ADMIN));
		requestId = verifications.saveAndFlush(new DoctorVerification(applicant, VerificationType.NEW, "TEST-001",
				"Specialty", "Doctor", "Test clinic", (short) 2020, Instant.parse("2026-01-01T00:00:00Z"), "v1"))
			.getId();
		history.saveAndFlush(new VerificationHistoryEntry(requestId, applicant, HistoryAction.SUBMITTED,
				null, PENDING, null));
	}

	@Test
	void submissionAndCancellationDoNotNotify() {
		history.saveAndFlush(new VerificationHistoryEntry(requestId, null, HistoryAction.CANCELLED,
				PENDING, CANCELLED, null));

		assertThat(sql.queryForList("select id from notifications where related_id = ?", UUID.class, requestId))
			.isEmpty();
	}

	@Test
	void deliversApprovalOnceAndKeepsRevocationForSuspendedApplicant() {
		var approval = history.saveAndFlush(new VerificationHistoryEntry(requestId, admin, HistoryAction.APPROVED,
				PENDING, APPROVED, null));
		history.save(approval);
		assertThat(summary(approval, "VERIFICATION_APPROVED")).contains("Chúc mừng");

		sql.update("update accounts set status = 'SUSPENDED' where id = ?", applicant);
		var revocation = history.saveAndFlush(new VerificationHistoryEntry(requestId, admin, HistoryAction.REVOKED,
				APPROVED, REVOKED, "Giấy phép hết hạn"));
		assertThat(summary(revocation, "VERIFICATION_REVOKED")).contains("Giấy phép hết hạn");
	}

	@Test
	void includesTheDecisionReasonWhenTheHistoryOnlyRecordsTheTransition() {
		sql.update("""
				update doctor_verifications set status = 'REJECTED', decided_at = now(), rejection_reason = ?
				where id = ?
				""", "Cần bổ sung giấy tờ", requestId);
		entities.clear();
		var rejection = history.save(new VerificationHistoryEntry(requestId, admin, HistoryAction.REJECTED,
				PENDING, REJECTED, null));
		assertThat(summary(rejection, "VERIFICATION_REJECTED")).isEqualTo("Cần bổ sung giấy tờ");
	}

	@Test
	void notifiesEachRejectionButNotReopeningAndPreservesUnicodeAtTheSummaryLimit() {
		var first = history.saveAndFlush(new VerificationHistoryEntry(requestId, admin, HistoryAction.REJECTED,
				PENDING, REJECTED, "Ảnh không rõ"));
		history.saveAndFlush(new VerificationHistoryEntry(requestId, admin, HistoryAction.REOPENED,
				REJECTED, PENDING, null));
		String prefix = "a".repeat(498) + "📄";
		var second = history.saveAndFlush(new VerificationHistoryEntry(requestId, admin, HistoryAction.REJECTED,
				PENDING, REJECTED, prefix + "xyz"));

		assertThat(sql.queryForList("select event_id from notifications where related_id = ?", UUID.class, requestId))
			.containsExactlyInAnyOrder(first.getId(), second.getId());
		assertThat(summary(first, "VERIFICATION_REJECTED")).contains("Ảnh không rõ");
		assertThat(summary(second, "VERIFICATION_REJECTED")).isEqualTo(prefix + "…");
	}

	private String summary(VerificationHistoryEntry entry, String type) {
		var row = sql.queryForMap("""
				select type, actor_id, recipient_id, related_type, related_id, status, read_at, summary
				from notifications where event_id = ?
				""", entry.getId());
		assertThat(row).containsEntry("type", type)
			.containsEntry("actor_id", admin).containsEntry("recipient_id", applicant)
			.containsEntry("related_type", "DOCTOR_VERIFICATION").containsEntry("related_id", requestId)
			.containsEntry("status", "UNREAD").containsEntry("read_at", null);
		return (String) row.get("summary");
	}

	private UUID account(Role role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Verification test user', 'unused-test-hash', true, ?)
				""", id, id + "@example.test", "verify." + id, role.name());
		return id;
	}
}
