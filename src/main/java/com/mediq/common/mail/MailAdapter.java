package com.mediq.common.mail;

/** Port for sending transactional emails via SMTP (Mailpit in dev, Gmail SMTP in production). */
public interface MailAdapter {

	void send(String to, String subject, String htmlBody, String textBody);

}
