package com.mediq.common.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class MailPropertiesTest {

	@Test
	void stripsWhitespaceAndTrailingSlashFromPublicUrl() {
		MailProperties properties = new MailProperties("  no-reply@mediq.health  ", " https://mediq.health/ ",
				new MailProperties.Outbox(Duration.ofSeconds(5), 20));

		assertThat(properties.from()).isEqualTo("no-reply@mediq.health");
		assertThat(properties.publicUrl()).isEqualTo("https://mediq.health");
	}

	@Test
	void rejectsBlankOrInvalidConfigurationFailFast() {
		MailProperties.Outbox validOutbox = new MailProperties.Outbox(Duration.ofSeconds(5), 20);

		assertThatThrownBy(() -> new MailProperties("   ", "https://mediq.health", validOutbox))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("mediq.mail.from");

		assertThatThrownBy(() -> new MailProperties("no-reply@mediq.health", "", validOutbox))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("mediq.mail.public-url");

		assertThatThrownBy(() -> new MailProperties("no-reply@mediq.health", "https://mediq.health", null))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("mediq.mail.outbox");

		assertThatThrownBy(() -> new MailProperties.Outbox(Duration.ZERO, 20))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("poll-delay");

		assertThatThrownBy(() -> new MailProperties.Outbox(Duration.ofSeconds(5), 0))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("batch-size");
	}

}
