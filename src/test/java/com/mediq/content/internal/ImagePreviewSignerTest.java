package com.mediq.content.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import javax.crypto.KeyGenerator;

import org.junit.jupiter.api.Test;

class ImagePreviewSignerTest {

	@Test
	void expiresAtFifteenMinutesAndIsBoundToOneImageVariantAndUploader() throws Exception {
		Clock clock = Clock.fixed(Instant.parse("2026-12-07T04:30:00Z"), ZoneOffset.UTC);
		var key = KeyGenerator.getInstance("HmacSHA256").generateKey();
		ImagePreviewSigner signer = new ImagePreviewSigner(key, clock);
		UUID uploader = UUID.randomUUID();
		UUID image = UUID.randomUUID();
		long expires = signer.expiresAt();
		String signature = signer.sign(uploader, image, "original", expires);

		assertThat(expires).isEqualTo(clock.instant().plus(Duration.ofMinutes(15)).getEpochSecond());
		assertThat(signer.isValid(uploader, image, "original", expires, signature)).isTrue();
		assertThat(signer.isValid(uploader, image, "display", expires, signature)).isFalse();
		assertThat(signer.isValid(UUID.randomUUID(), image, "original", expires, signature)).isFalse();
		assertThat(signer.isValid(uploader, UUID.randomUUID(), "original", expires, signature)).isFalse();
		ImagePreviewSigner afterExpiry = new ImagePreviewSigner(key, Clock.offset(clock, Duration.ofMinutes(15)));
		assertThat(afterExpiry.isValid(uploader, image, "original", expires, signature)).isFalse();
	}

}
