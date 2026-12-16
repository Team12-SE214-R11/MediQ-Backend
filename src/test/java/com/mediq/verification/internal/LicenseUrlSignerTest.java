package com.mediq.verification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The address of an evidence file is bound to one viewer, one file and a short, capped lifetime (BR-33). */
class LicenseUrlSignerTest {

	private static final Instant START = Instant.parse("2026-12-16T03:00:00.750Z");

	private final UUID viewer = UUID.randomUUID();
	private final UUID file = UUID.randomUUID();
	private MutableClock clock;
	private LicenseUrlSigner signer;

	@BeforeEach
	void setUp() {
		clock = new MutableClock(START);
		signer = new LicenseUrlSigner(
				new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "HmacSHA256"),
				clock);
	}

	private long inSeconds(long seconds) {
		return START.getEpochSecond() + seconds;
	}

	@Test
	void aFreshSignatureForTheSameViewerAndFileIsAccepted() {
		long expires = inSeconds(60);
		assertThat(signer.isValid(viewer, file, expires, signer.sign(viewer, file, expires))).isTrue();
	}

	@Test
	void aChangedSignatureViewerFileOrExpiryIsRejected() {
		long expires = inSeconds(60);
		String signature = signer.sign(viewer, file, expires);

		assertThat(signer.isValid(viewer, file, expires, signature.substring(1) + "x")).isFalse();
		assertThat(signer.isValid(viewer, file, expires, "")).isFalse();
		assertThat(signer.isValid(UUID.randomUUID(), file, expires, signature)).isFalse();
		assertThat(signer.isValid(viewer, UUID.randomUUID(), expires, signature)).isFalse();
		assertThat(signer.isValid(viewer, file, expires + 1, signature)).isFalse();
	}

	@Test
	void aSignatureMadeWithAnotherKeyIsRejected() {
		LicenseUrlSigner other = new LicenseUrlSigner(
				new SecretKeySpec("ffffffffffffffffffffffffffffffff".getBytes(StandardCharsets.UTF_8), "HmacSHA256"),
				clock);
		long expires = inSeconds(60);
		assertThat(signer.isValid(viewer, file, expires, other.sign(viewer, file, expires))).isFalse();
	}

	@Test
	void anExpiredAddressIsRejected() {
		long expires = inSeconds(60);
		String signature = signer.sign(viewer, file, expires);

		clock.advance(Duration.ofSeconds(59));
		assertThat(signer.isValid(viewer, file, expires, signature)).isTrue();
		clock.advance(Duration.ofSeconds(1));
		assertThat(signer.isValid(viewer, file, expires, signature)).isFalse();
		clock.advance(Duration.ofHours(1));
		assertThat(signer.isValid(viewer, file, expires, signature)).isFalse();
	}

	@Test
	void anAddressValidForLongerThanTheLifetimeIsRejectedEvenWithAGoodSignature() {
		long limit = START.getEpochSecond() + LicenseUrlSigner.TTL.toSeconds();
		assertThat(signer.isValid(viewer, file, limit, signer.sign(viewer, file, limit))).isTrue();
		assertThat(signer.isValid(viewer, file, limit + 1, signer.sign(viewer, file, limit + 1))).isFalse();
	}

	@Test
	void theExpiryIsFifteenMinutesInWholeSeconds() {
		assertThat(signer.expiry(null)).isEqualTo(Instant.ofEpochSecond(inSeconds(15 * 60)));
		assertThat(signer.expiry(START.plus(Duration.ofDays(30)))).isEqualTo(Instant.ofEpochSecond(inSeconds(15 * 60)));
	}

	@Test
	void theExpiryNeverPassesTheRetentionDateOfTheFiles() {
		Instant purgeAt = START.plus(Duration.ofMinutes(5));
		assertThat(signer.expiry(purgeAt)).isEqualTo(Instant.ofEpochSecond(purgeAt.getEpochSecond()));
	}

	private static final class MutableClock extends Clock {

		private Instant now;

		MutableClock(Instant now) {
			this.now = now;
		}

		void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}

	}

}
