package com.mediq.common.mail;

/** Outbox delivery states matching {@code email_outbox.chk_email_outbox_status}. */
public enum EmailOutboxStatus {
	PENDING,
	SENT,
	FAILED
}
