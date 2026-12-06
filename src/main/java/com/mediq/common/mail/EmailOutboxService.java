package com.mediq.common.mail;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.mail.entity.EmailOutbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Enqueues transactional emails into {@code email_outbox} inside the business transaction and dispatches pending rows
 * outside database transactions .
 */
@Service
public class EmailOutboxService {

	private static final Logger log = LoggerFactory.getLogger(EmailOutboxService.class);
	private static final Duration BASE_RETRY_DELAY = Duration.ofSeconds(30);
	private static final Duration DISPATCH_LEASE = Duration.ofMinutes(2);

	private final EmailOutboxRepository repository;
	private final MailAdapter mailAdapter;
	private final MailProperties properties;
	private final EmailTemplateRenderer templateRenderer;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;
	private final TransactionTemplate requiresNewTx;

	public EmailOutboxService(EmailOutboxRepository repository, MailAdapter mailAdapter, MailProperties properties,
			EmailTemplateRenderer templateRenderer, ApplicationEventPublisher eventPublisher, Clock clock,
			PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.mailAdapter = mailAdapter;
		this.properties = properties;
		this.templateRenderer = templateRenderer;
		this.eventPublisher = eventPublisher;
		this.clock = clock;
		this.requiresNewTx = new TransactionTemplate(transactionManager);
		this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@Transactional
	public UUID enqueueVerificationEmail(UUID accountId, String toEmail, String displayName, String rawToken,
			Instant expiresAt) {
		String verifyUrl = properties.publicUrl() + "/verify-email?token=" + urlEncode(rawToken) + "&email="
				+ urlEncode(toEmail);
		EmailOutbox saved = repository.save(EmailOutbox.pending(accountId, toEmail, MailTemplate.EMAIL_VERIFICATION,
				Map.of("displayName", displayName, "verificationUrl", verifyUrl, "token", rawToken), clock.instant(),
				expiresAt));
		eventPublisher.publishEvent(new EmailEnqueuedEvent(saved.getId()));
		return saved.getId();
	}

	@Transactional
	public UUID enqueuePasswordResetEmail(UUID accountId, String toEmail, String displayName, String rawToken,
			Instant expiresAt) {
		String resetUrl = properties.publicUrl() + "/forgot-password?token=" + urlEncode(rawToken);
		EmailOutbox saved = repository.save(EmailOutbox.pending(accountId, toEmail, MailTemplate.PASSWORD_RESET,
				Map.of("displayName", displayName, "resetUrl", resetUrl, "token", rawToken), clock.instant(),
				expiresAt));
		eventPublisher.publishEvent(new EmailEnqueuedEvent(saved.getId()));
		return saved.getId();
	}

	/** Marks overdue {@code PENDING} outbox rows as {@code FAILED} ({@code EXPIRED}) and clears their payloads. */
	@Transactional
	public int expireOverduePending(int batchSize) {
		return repository.expireOverduePending(clock.instant(), batchSize);
	}

	/** Physically removes completed outbox rows older than {@code retention}. */
	@Transactional
	public int purgeCompletedOlderThan(Duration retention, int batchSize) {
		return repository.purgeCompletedOlderThan(clock.instant().minus(retention), batchSize);
	}

	public int dispatchDueEmails() {
		Instant now = clock.instant();
		List<EmailOutbox> due = repository.findDuePending(now, PageRequest.of(0, properties.outbox().batchSize()));
		int processed = 0;
		for (EmailOutbox entry : due) {
			if (dispatchSingle(entry.getId())) {
				processed++;
			}
		}
		return processed;
	}

	/** Atomically claims a due {@code PENDING} row and dispatches its email outside database transactions. */
	public boolean dispatchSingle(UUID outboxId) {
		EmailOutbox entry = claimPendingEntry(outboxId);
		if (entry == null) {
			return false;
		}

		EmailTemplateRenderer.RenderedEmail rendered = templateRenderer.render(entry);
		try {
			mailAdapter.send(entry.getToEmail(), rendered.subject(), rendered.htmlBody(), rendered.textBody());
			Instant sentAt = clock.instant();
			requiresNewTx.executeWithoutResult(status -> repository.findById(outboxId).ifPresent(target -> {
				if (target.getStatus() == EmailOutboxStatus.PENDING) {
					target.markSent(sentAt);
					repository.save(target);
				}
			}));
			return true;
		}
		catch (RuntimeException ex) {
			log.warn("Failed to deliver outbox email {} (template={}): {}", outboxId, entry.getTemplate(),
					ex.getMessage());
			Instant failedAt = clock.instant();
			requiresNewTx.executeWithoutResult(status -> repository.findById(outboxId).ifPresent(target -> {
				if (target.getStatus() == EmailOutboxStatus.PENDING) {
					long multiplier = 1L << Math.min(target.getAttempts(), 4);
					Instant nextAttempt = failedAt.plus(BASE_RETRY_DELAY.multipliedBy(multiplier));
					target.recordFailure(ex.getClass().getSimpleName() + ": " + ex.getMessage(), nextAttempt);
					repository.save(target);
				}
			}));
			return false;
		}
	}

	/** Claims one due {@code PENDING} row atomically via a short lease so overlapping dispatchers cannot double-send. */
	private EmailOutbox claimPendingEntry(UUID outboxId) {
		return requiresNewTx.execute(status -> {
			Instant now = clock.instant();
			if (repository.claimPendingDispatch(outboxId, now, now.plus(DISPATCH_LEASE)) != 1) {
				return null;
			}
			EmailOutbox entry = repository.findById(outboxId).orElse(null);
			if (entry == null || entry.getStatus() != EmailOutboxStatus.PENDING) {
				return null;
			}
			if (!entry.getExpiresAt().isAfter(now)) {
				entry.markExpired("Link expired before email delivery");
				repository.save(entry);
				return null;
			}
			return entry;
		});
	}

	private static String urlEncode(String raw) {
		return URLEncoder.encode(raw, StandardCharsets.UTF_8);
	}

}
