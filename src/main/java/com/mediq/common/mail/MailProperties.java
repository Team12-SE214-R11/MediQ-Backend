package com.mediq.common.mail;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Mail and outbox configuration properties bound from {@code mediq.mail.*} in {@code application.yml} / {@code .env}.
 */
@ConfigurationProperties(prefix = "mediq.mail")
public record MailProperties(String from, String publicUrl, Outbox outbox) {

	public MailProperties {
		if (from == null || from.isBlank()) {
			throw new IllegalArgumentException("mediq.mail.from must be configured");
		}
		from = from.strip();
		if (publicUrl == null || publicUrl.isBlank()) {
			throw new IllegalArgumentException("mediq.mail.public-url must be configured");
		}
		publicUrl = publicUrl.strip();
		if (publicUrl.endsWith("/")) {
			publicUrl = publicUrl.substring(0, publicUrl.length() - 1);
		}
		if (outbox == null) {
			throw new IllegalArgumentException("mediq.mail.outbox must be configured");
		}
	}

	public record Outbox(Duration pollDelay, int batchSize) {

		public Outbox {
			if (pollDelay == null || pollDelay.isNegative() || pollDelay.isZero()) {
				throw new IllegalArgumentException("mediq.mail.outbox.poll-delay must be positive");
			}
			if (batchSize <= 0) {
				throw new IllegalArgumentException("mediq.mail.outbox.batch-size must be positive");
			}
		}

	}

}
