package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.mail.EmailOutboxRepository;
import com.mediq.common.mail.EmailOutboxStatus;
import com.mediq.common.mail.MailTemplate;
import com.mediq.common.mail.entity.EmailOutbox;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.content.ImageRepository;
import com.mediq.content.entity.Image;
import com.mediq.job.AccountAutoUnsuspendJob;
import com.mediq.job.EmailOutboxRetryJob;
import com.mediq.job.JobName;
import com.mediq.job.JobRunRepository;
import com.mediq.job.JobRunStatus;
import com.mediq.job.LicenseFilePurgeJob;
import com.mediq.job.OrphanImageCleanupJob;
import com.mediq.job.entity.JobRun;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Verifies {@code ORPHAN_IMAGE_CLEANUP}, {@code LICENSE_FILE_PURGE}, {@code ACCOUNT_AUTO_UNSUSPEND},
 * {@code EMAIL_OUTBOX_RETRY}, and {@code job_runs} recording against real PostgreSQL and Redis.
 */
@SpringBootTest(properties = "mediq.scheduling.enabled=false")
class ScheduledJobsIntegrationTest {

	@Autowired
	private OrphanImageCleanupJob orphanImageCleanupJob;

	@Autowired
	private LicenseFilePurgeJob licenseFilePurgeJob;

	@Autowired
	private AccountAutoUnsuspendJob accountAutoUnsuspendJob;

	@Autowired
	private EmailOutboxRetryJob emailOutboxRetryJob;

	@Autowired
	private ImageRepository imageRepository;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private UserAccountService userAccountService;

	@Autowired
	private EmailOutboxRepository emailOutboxRepository;

	@Autowired
	private JobRunRepository jobRunRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private TransactionOperations transactionOperations;

	@MockitoBean
	private StorageAdapter storageAdapter;

	private final List<UUID> createdAccountIds = new ArrayList<>();
	private final List<UUID> createdImageIds = new ArrayList<>();
	private final List<UUID> createdOutboxIds = new ArrayList<>();
	private final List<UUID> createdVerificationIds = new ArrayList<>();
	private final List<String> createdRedisKeys = new ArrayList<>();

	@BeforeEach
	void clearShedLockRows() {
		jdbcTemplate.update("DELETE FROM shedlock");
	}

	@AfterEach
	void cleanUp() {
		if (!createdRedisKeys.isEmpty()) {
			redisTemplate.delete(createdRedisKeys);
			createdRedisKeys.clear();
		}
		if (!createdOutboxIds.isEmpty()) {
			for (UUID id : createdOutboxIds) {
				jdbcTemplate.update("DELETE FROM email_outbox WHERE id = ?", id);
			}
			createdOutboxIds.clear();
		}
		if (!createdVerificationIds.isEmpty()) {
			transactionOperations.executeWithoutResult(status -> {
				for (UUID id : createdVerificationIds) {
					jdbcTemplate.update("DELETE FROM license_files WHERE verification_id = ?", id);
					jdbcTemplate.update("DELETE FROM doctor_verifications WHERE id = ?", id);
				}
			});
			createdVerificationIds.clear();
		}
		if (!createdImageIds.isEmpty()) {
			jdbcTemplate.execute("ALTER TABLE images DISABLE TRIGGER trg_images_lifecycle");
			try {
				for (UUID id : createdImageIds) {
					jdbcTemplate.update("DELETE FROM images WHERE id = ?", id);
				}
			}
			finally {
				jdbcTemplate.execute("ALTER TABLE images ENABLE TRIGGER trg_images_lifecycle");
			}
			createdImageIds.clear();
		}
		if (!createdAccountIds.isEmpty()) {
			jdbcTemplate.execute("ALTER TABLE accounts DISABLE TRIGGER trg_accounts_guard");
			try {
				for (UUID id : createdAccountIds) {
					jdbcTemplate.update("DELETE FROM accounts WHERE id = ?", id);
				}
			}
			finally {
				jdbcTemplate.execute("ALTER TABLE accounts ENABLE TRIGGER trg_accounts_guard");
			}
			createdAccountIds.clear();
		}
		jdbcTemplate.update("DELETE FROM job_runs");
		jdbcTemplate.update("DELETE FROM shedlock");
	}

	@Test
	void orphanImageCleanupPurgesOnlyPendingOlderThanOneHourAndLogsJobRun() {
		Account uploader = createActiveAccount();
		Image stale = imageRepository.saveAndFlush(new Image(uploader.getId(), "stale/orig.jpg", "stale/disp.jpg",
				"stale/thumb.jpg", "image/jpeg", 1024));
		Image recent = imageRepository.saveAndFlush(new Image(uploader.getId(), "recent/orig.jpg", "recent/disp.jpg",
				"recent/thumb.jpg", "image/jpeg", 1024));
		createdImageIds.add(stale.getId());
		createdImageIds.add(recent.getId());

		// Bypass immutable uploaded_at column check via trigger toggle to age only the stale row beyond 1 hour.
		jdbcTemplate.execute("ALTER TABLE images DISABLE TRIGGER trg_images_lifecycle");
		try {
			jdbcTemplate.update("UPDATE images SET uploaded_at = ? WHERE id = ?",
					Timestamp.from(Instant.now().minus(Duration.ofHours(2))), stale.getId());
		}
		finally {
			jdbcTemplate.execute("ALTER TABLE images ENABLE TRIGGER trg_images_lifecycle");
		}

		orphanImageCleanupJob.run();

		verify(storageAdapter).deletePublicObjects(List.of("stale/orig.jpg", "stale/disp.jpg", "stale/thumb.jpg"));
		assertThat(imageRepository.findById(stale.getId())).isEmpty();
		assertThat(imageRepository.findById(recent.getId())).isPresent();

		List<JobRun> runs = jobRunRepository.findTop20ByJobNameOrderByStartedAtDesc(JobName.ORPHAN_IMAGE_CLEANUP);
		assertThat(runs).isNotEmpty();
		assertThat(runs.get(0).getStatus()).isEqualTo(JobRunStatus.SUCCESS);
		assertThat(runs.get(0).getProcessedCount()).isEqualTo(1);
	}

	@Test
	void accountAutoUnsuspendReactivatesExpiredWithoutAuditOrClearingTokenValidAfter() {
		Account expired = createActiveAccount();
		Account indefinite = createActiveAccount();

		userAccountService.suspendAccount(expired.getId(), Instant.now().minus(Duration.ofMinutes(5)), "Expired ban");
		userAccountService.suspendAccount(indefinite.getId(), null, "Permanent ban");
		Instant cutoffBeforeUnsuspend = accountRepository.findById(expired.getId()).orElseThrow().getTokenValidAfter();
		Integer auditCountBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class);

		accountAutoUnsuspendJob.run();

		Account refreshedExpired = accountRepository.findById(expired.getId()).orElseThrow();
		Account refreshedIndefinite = accountRepository.findById(indefinite.getId()).orElseThrow();
		assertThat(refreshedExpired.getStatus()).isEqualTo(AccountStatus.ACTIVE);
		assertThat(refreshedExpired.getSuspendedUntil()).isNull();
		assertThat(refreshedExpired.getTokenValidAfter()).isEqualTo(cutoffBeforeUnsuspend);
		assertThat(refreshedIndefinite.getStatus()).isEqualTo(AccountStatus.SUSPENDED);

		String cached = redisTemplate.opsForValue().get("mediq:token_valid_after:" + expired.getId());
		assertThat(cached).isEqualTo(Long.toString(cutoffBeforeUnsuspend.toEpochMilli()));

		Integer auditCountAfter = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class);
		assertThat(auditCountAfter).isEqualTo(auditCountBefore);

		List<JobRun> runs = jobRunRepository.findTop20ByJobNameOrderByStartedAtDesc(JobName.ACCOUNT_AUTO_UNSUSPEND);
		assertThat(runs).isNotEmpty();
		assertThat(runs.get(0).getStatus()).isEqualTo(JobRunStatus.SUCCESS);
		assertThat(runs.get(0).getProcessedCount()).isEqualTo(1);
	}

	@Test
	void emailOutboxRetryClosesExpiredPendingAndPurgesOldCompletedRows() {
		Account account = createActiveAccount();
		Instant now = Instant.now();

		EmailOutbox overdue = emailOutboxRepository.saveAndFlush(EmailOutbox.pending(account.getId(), account.getEmail(),
				MailTemplate.EMAIL_VERIFICATION, Map.of("token", "secret"), now.minusSeconds(120),
				now.minusSeconds(60)));
		EmailOutbox oldSent = EmailOutbox.pending(account.getId(), account.getEmail(), MailTemplate.PASSWORD_RESET,
				Map.of("token", "old"), now.minus(Duration.ofDays(8)), now.minus(Duration.ofDays(7)));
		oldSent.markSent(now.minus(Duration.ofDays(8)));
		oldSent = emailOutboxRepository.saveAndFlush(oldSent);
		createdOutboxIds.add(overdue.getId());
		createdOutboxIds.add(oldSent.getId());

		emailOutboxRetryJob.run();

		EmailOutbox updatedOverdue = emailOutboxRepository.findById(overdue.getId()).orElseThrow();
		assertThat(updatedOverdue.getStatus()).isEqualTo(EmailOutboxStatus.FAILED);
		assertThat(updatedOverdue.getLastError()).isEqualTo("EXPIRED");
		assertThat(updatedOverdue.getPayload()).isEmpty();
		assertThat(emailOutboxRepository.findById(oldSent.getId())).isEmpty();

		List<JobRun> runs = jobRunRepository.findTop20ByJobNameOrderByStartedAtDesc(JobName.EMAIL_OUTBOX_RETRY);
		assertThat(runs).isNotEmpty();
		assertThat(runs.get(0).getStatus()).isEqualTo(JobRunStatus.SUCCESS);
		assertThat(runs.get(0).getProcessedCount()).isGreaterThanOrEqualTo(2);
	}

	@Test
	void licenseFilePurgeClaimsDeletesPrivateObjectsClearsFilenameAndLogsJobRun() {
		Account dueAccount = createActiveAccount();
		Account recentAccount = createActiveAccount();
		Instant now = Instant.now();

		UUID dueVerificationId = UUID.randomUUID();
		UUID recentVerificationId = UUID.randomUUID();
		UUID dueFileId = UUID.randomUUID();
		UUID recentFileId = UUID.randomUUID();
		String dueKey = "licenses/" + dueVerificationId + "/due-cert.png";
		String recentKey = "licenses/" + recentVerificationId + "/recent-cert.png";

		transactionOperations.executeWithoutResult(status -> {
			insertVerificationWithFile(dueVerificationId, dueAccount.getId(), now.minus(Duration.ofDays(31)), dueFileId,
					dueKey, "nguyen-van-a-license.png");
			insertVerificationWithFile(recentVerificationId, recentAccount.getId(), now.minus(Duration.ofDays(5)),
					recentFileId, recentKey, "tran-thi-b-license.png");
		});
		createdVerificationIds.add(dueVerificationId);
		createdVerificationIds.add(recentVerificationId);

		licenseFilePurgeJob.run();

		verify(storageAdapter).deletePrivateObject(dueKey);
		verify(storageAdapter, never()).deletePrivateObject(recentKey);

		Timestamp purgeStartedAt = jdbcTemplate.queryForObject(
				"SELECT license_files_purge_started_at FROM doctor_verifications WHERE id = ?", Timestamp.class,
				dueVerificationId);
		assertThat(purgeStartedAt).isNotNull();

		Map<String, Object> dueFileRow = jdbcTemplate.queryForMap(
				"SELECT purged_at, original_filename FROM license_files WHERE id = ?", dueFileId);
		assertThat(dueFileRow.get("purged_at")).isNotNull();
		assertThat(dueFileRow.get("original_filename")).isNull();

		Map<String, Object> recentFileRow = jdbcTemplate.queryForMap(
				"SELECT purged_at, original_filename FROM license_files WHERE id = ?", recentFileId);
		assertThat(recentFileRow.get("purged_at")).isNull();
		assertThat(recentFileRow.get("original_filename")).isEqualTo("tran-thi-b-license.png");

		List<JobRun> runs = jobRunRepository.findTop20ByJobNameOrderByStartedAtDesc(JobName.LICENSE_FILE_PURGE);
		assertThat(runs).isNotEmpty();
		assertThat(runs.get(0).getStatus()).isEqualTo(JobRunStatus.SUCCESS);
		assertThat(runs.get(0).getProcessedCount()).isGreaterThanOrEqualTo(1);
	}

	private void insertVerificationWithFile(UUID verificationId, UUID accountId, Instant decidedAt, UUID fileId,
			String objectKey, String originalFilename) {
		Timestamp decidedTs = Timestamp.from(decidedAt);
		Timestamp submittedTs = Timestamp.from(decidedAt.minus(Duration.ofDays(1)));
		jdbcTemplate.update("""
				INSERT INTO doctor_verifications (
				    id, account_id, type, status, license_number, specialty, professional_title,
				    workplace, practice_start_year, consented_at, consent_version, rejection_reason,
				    submitted_at, decided_at
				) VALUES (?, ?, 'NEW', 'REJECTED', 'BYT-12345', 'Cardiology', 'MD', 'Cho Ray', 2015, ?, 'v1',
				    'Blurry document', ?, ?)
				""", verificationId, accountId, submittedTs, submittedTs, decidedTs);
		jdbcTemplate.update("""
				INSERT INTO license_files (id, verification_id, object_key, original_filename, mime_type, size_bytes)
				VALUES (?, ?, ?, ?, 'image/png', 1024)
				""", fileId, verificationId, objectKey, originalFilename);
	}

	private Account createActiveAccount() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("job.it." + suffix + "@example.test", "job_it_" + suffix,
				"Job Tester", "hash", Instant.now());
		account.markEmailVerified();
		Account saved = accountRepository.saveAndFlush(account);
		createdAccountIds.add(saved.getId());
		createdRedisKeys.add("mediq:token_valid_after:" + saved.getId());
		return saved;
	}

}
