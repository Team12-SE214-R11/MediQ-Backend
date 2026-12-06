package com.mediq.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.mediq.job.entity.JobRun;
import com.mediq.job.internal.JobRunTracker;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

class JobRunTrackerTest {

	private static final Instant NOW = Instant.parse("2026-12-06T04:00:00Z");

	@Test
	void trackRecordsSuccessAndProcessedCount() {
		JobRunRepository repo = mock(JobRunRepository.class);
		JobRun[] holder = new JobRun[1];
		UUID runId = UUID.randomUUID();
		when(repo.saveAndFlush(any(JobRun.class))).thenAnswer(inv -> {
			JobRun run = inv.getArgument(0);
			ReflectionTestUtils.setField(run, "id", runId);
			holder[0] = run;
			return run;
		});
		when(repo.findById(runId)).thenAnswer(inv -> Optional.of(holder[0]));
		when(repo.save(any(JobRun.class))).thenAnswer(inv -> inv.getArgument(0));

		JobRunTracker tracker = new JobRunTracker(repo, noopTxManager(), Clock.fixed(NOW, ZoneOffset.UTC));
		int count = tracker.track(JobName.ACCOUNT_AUTO_UNSUSPEND, () -> 7);

		assertThat(count).isEqualTo(7);
		assertThat(holder[0].getStatus()).isEqualTo(JobRunStatus.SUCCESS);
		assertThat(holder[0].getProcessedCount()).isEqualTo(7);
		assertThat(holder[0].getFinishedAt()).isEqualTo(NOW);
	}

	@Test
	void trackRecordsFailedAndTruncatesLongErrorMessage() {
		JobRunRepository repo = mock(JobRunRepository.class);
		JobRun[] holder = new JobRun[1];
		UUID runId = UUID.randomUUID();
		when(repo.saveAndFlush(any(JobRun.class))).thenAnswer(inv -> {
			JobRun run = inv.getArgument(0);
			ReflectionTestUtils.setField(run, "id", runId);
			holder[0] = run;
			return run;
		});
		when(repo.findById(runId)).thenAnswer(inv -> Optional.of(holder[0]));
		when(repo.save(any(JobRun.class))).thenAnswer(inv -> inv.getArgument(0));

		JobRunTracker tracker = new JobRunTracker(repo, noopTxManager(), Clock.fixed(NOW, ZoneOffset.UTC));
		String longMsg = "x".repeat(1200);

		assertThatThrownBy(() -> tracker.track(JobName.ORPHAN_IMAGE_CLEANUP, () -> {
			throw new IllegalStateException(longMsg);
		})).isInstanceOf(IllegalStateException.class);

		assertThat(holder[0].getStatus()).isEqualTo(JobRunStatus.FAILED);
		assertThat(holder[0].getErrorMessage()).hasSize(1000);
		assertThat(holder[0].getFinishedAt()).isEqualTo(NOW);
	}

	private static PlatformTransactionManager noopTxManager() {
		return new PlatformTransactionManager() {
			@Override
			public TransactionStatus getTransaction(TransactionDefinition definition) {
				return new SimpleTransactionStatus();
			}

			@Override
			public void commit(TransactionStatus status) {
			}

			@Override
			public void rollback(TransactionStatus status) {
			}
		};
	}

}
