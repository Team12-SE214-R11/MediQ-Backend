package com.mediq.common.mail.entity;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.mail.EmailOutboxStatus;
import com.mediq.common.mail.MailTemplate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Transactional email outbox row mapped to {@code email_outbox} .
 * Payload stores template variables while {@code PENDING} and is cleared to {@code {}} upon completion.
 */
@Entity
@Table(name = "email_outbox")
public class EmailOutbox {

	private static final short DEFAULT_MAX_ATTEMPTS = 5;
	private static final int MAX_ERROR_LENGTH = 500;

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(name = "account_id")
	private UUID accountId;

	@Column(name = "to_email", nullable = false, length = 254)
	private String toEmail;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 50)
	private MailTemplate template;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "jsonb", nullable = false)
	private Map<String, String> payload = new LinkedHashMap<>();

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private EmailOutboxStatus status = EmailOutboxStatus.PENDING;

	@Column(nullable = false)
	private short attempts = 0;

	@Column(name = "max_attempts", nullable = false)
	private short maxAttempts = DEFAULT_MAX_ATTEMPTS;

	@Column(name = "next_attempt_at", nullable = false)
	private Instant nextAttemptAt;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	@Column(name = "last_error", length = MAX_ERROR_LENGTH)
	private String lastError;

	@Column(name = "sent_at")
	private Instant sentAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected EmailOutbox() {
	}

	public static EmailOutbox pending(UUID accountId, String toEmail, MailTemplate template,
			Map<String, String> payload, Instant now, Instant expiresAt) {
		EmailOutbox entry = new EmailOutbox();
		entry.accountId = accountId;
		entry.toEmail = toEmail;
		entry.template = template;
		entry.payload = new LinkedHashMap<>(payload);
		entry.status = EmailOutboxStatus.PENDING;
		entry.attempts = 0;
		entry.maxAttempts = DEFAULT_MAX_ATTEMPTS;
		entry.nextAttemptAt = now;
		entry.expiresAt = expiresAt;
		entry.createdAt = now;
		return entry;
	}

	public void markSent(Instant sentAt) {
		this.status = EmailOutboxStatus.SENT;
		this.sentAt = sentAt;
		this.payload = new LinkedHashMap<>();
		this.lastError = null;
	}

	public void markExpired(String reason) {
		this.status = EmailOutboxStatus.FAILED;
		this.payload = new LinkedHashMap<>();
		this.lastError = truncate(reason);
	}

	public void recordFailure(String errorMessage, Instant nextAttemptAt) {
		this.attempts = (short) (this.attempts + 1);
		this.lastError = truncate(errorMessage);
		if (this.attempts >= this.maxAttempts) {
			this.status = EmailOutboxStatus.FAILED;
			this.payload = new LinkedHashMap<>();
		}
		else {
			this.nextAttemptAt = nextAttemptAt;
		}
	}

	private static String truncate(String value) {
		if (value == null) {
			return null;
		}
		return value.length() <= MAX_ERROR_LENGTH ? value : value.substring(0, MAX_ERROR_LENGTH);
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public String getToEmail() {
		return toEmail;
	}

	public MailTemplate getTemplate() {
		return template;
	}

	public Map<String, String> getPayload() {
		return payload;
	}

	public EmailOutboxStatus getStatus() {
		return status;
	}

	public short getAttempts() {
		return attempts;
	}

	public short getMaxAttempts() {
		return maxAttempts;
	}

	public Instant getNextAttemptAt() {
		return nextAttemptAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public String getLastError() {
		return lastError;
	}

	public Instant getSentAt() {
		return sentAt;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
