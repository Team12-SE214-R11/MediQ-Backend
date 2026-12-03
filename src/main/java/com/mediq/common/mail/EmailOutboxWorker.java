package com.mediq.common.mail;

import com.mediq.config.AsyncConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Dispatches outbox emails asynchronously after DB commit and polls periodically for retries. */
@Component
public class EmailOutboxWorker {

	private static final Logger log = LoggerFactory.getLogger(EmailOutboxWorker.class);

	private final EmailOutboxService outboxService;

	public EmailOutboxWorker(EmailOutboxService outboxService) {
		this.outboxService = outboxService;
	}

	@Async(AsyncConfig.MAIL_EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onEmailEnqueued(EmailEnqueuedEvent event) {
		try {
			outboxService.dispatchSingle(event.outboxId());
		}
		catch (RuntimeException ex) {
			log.warn("Immediate after-commit email dispatch failed for {}; scheduler will retry", event.outboxId(), ex);
		}
	}

	@Scheduled(fixedDelayString = "${mediq.mail.outbox.poll-delay}")
	public void pollPendingEmails() {
		outboxService.dispatchDueEmails();
	}

}
