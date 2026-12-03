package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.mediq.common.mail.EmailOutbox;
import com.mediq.common.mail.EmailOutboxRepository;
import com.mediq.common.mail.EmailOutboxService;
import com.mediq.common.mail.EmailOutboxStatus;
import com.mediq.common.mail.MailAdapter;
import com.mediq.common.mail.MailTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Verifies against real PostgreSQL that overlapping immediate dispatch and scheduled polling claim an outbox row
 * atomically and deliver the email at most once.
 */
@SpringBootTest
class EmailOutboxConcurrencyIntegrationTest {

	@Autowired
	private EmailOutboxService outboxService;

	@Autowired
	private EmailOutboxRepository outboxRepository;

	@MockitoBean
	private MailAdapter mailAdapter;

	private UUID createdOutboxId;

	@AfterEach
	void cleanUp() {
		if (createdOutboxId != null) {
			outboxRepository.deleteById(createdOutboxId);
			createdOutboxId = null;
		}
	}

	@Test
	void overlappingImmediateDispatchAndScheduledPollSendEmailOnlyOnce() throws Exception {
		Instant now = Instant.now();
		EmailOutbox saved = outboxRepository.save(EmailOutbox.pending(null, "concurrent.outbox@example.test",
				MailTemplate.EMAIL_VERIFICATION,
				java.util.Map.of("displayName", "Tester", "verificationUrl", "https://mediq.test/verify?token=t1",
						"token", "t1"),
				now.minusSeconds(5), now.plusSeconds(3600)));
		createdOutboxId = saved.getId();

		CountDownLatch firstSendEntered = new CountDownLatch(1);
		CountDownLatch releaseFirstSend = new CountDownLatch(1);
		doAnswer(invocation -> {
			firstSendEntered.countDown();
			assertThat(releaseFirstSend.await(5, TimeUnit.SECONDS)).isTrue();
			return null;
		}).when(mailAdapter).send(anyString(), anyString(), anyString(), anyString());

		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			Future<Boolean> immediate = pool.submit(() -> outboxService.dispatchSingle(createdOutboxId));
			assertThat(firstSendEntered.await(5, TimeUnit.SECONDS)).isTrue();

			Future<Integer> scheduled = pool.submit(() -> outboxService.dispatchDueEmails());
			assertThat(scheduled.get(5, TimeUnit.SECONDS)).isZero();

			releaseFirstSend.countDown();
			assertThat(immediate.get(5, TimeUnit.SECONDS)).isTrue();
		}

		verify(mailAdapter, times(1)).send(anyString(), anyString(), anyString(), anyString());
		EmailOutbox reloaded = outboxRepository.findById(createdOutboxId).orElseThrow();
		assertThat(reloaded.getStatus()).isEqualTo(EmailOutboxStatus.SENT);
	}

}
