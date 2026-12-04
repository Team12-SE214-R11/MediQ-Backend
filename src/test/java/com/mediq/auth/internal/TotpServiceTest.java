package com.mediq.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.mediq.security.SecurityProperties;
import org.junit.jupiter.api.Test;

class TotpServiceTest {

	// RFC 6238 ASCII "12345678901234567890" encoded as Base32.
	private static final String RFC_SECRET_BASE32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

	@Test
	void generatesValidBase32SecretsAndOtpAuthUrisAndVerifiesWithinPlusMinusOneStep() {
		TotpService totpService = new TotpService();
		String secret = totpService.generateSecret();
		assertThat(secret).matches("^[A-Z2-7]{32}$");

		String uri = totpService.buildOtpAuthUri("duy_nguyen", secret);
		assertThat(uri).isEqualTo(
				"otpauth://totp/MediQ%3Aduy_nguyen?secret=" + secret + "&issuer=MediQ&algorithm=SHA1&digits=6&period=30");

		// RFC 6238 test vector for t=59s -> 8-digit 94287082, 6-digit 287082.
		Instant t59 = Instant.ofEpochSecond(59);
		assertThat(TotpService.generateCodeAt(RFC_SECRET_BASE32, t59)).isEqualTo("287082");
		assertThat(totpService.verifyCode(RFC_SECRET_BASE32, "287082", t59)).isTrue();
		assertThat(totpService.verifyCode(RFC_SECRET_BASE32, "287082", t59.plusSeconds(30))).isTrue();
		assertThat(totpService.verifyCode(RFC_SECRET_BASE32, "287082", t59.minusSeconds(30))).isTrue();
		assertThat(totpService.verifyCode(RFC_SECRET_BASE32, "287082", t59.plusSeconds(61))).isFalse();
		assertThat(totpService.verifyCode(RFC_SECRET_BASE32, "000000", t59)).isFalse();
	}

	@Test
	void encryptsAndDecryptsTotpSecretWithAesGcm() {
		SecurityProperties props = new SecurityProperties(
				new SecurityProperties.Jwt("test-jwt-secret-with-at-least-32-bytes-length", Duration.ofMinutes(15),
						Duration.ofDays(7)),
				new SecurityProperties.Cookie(false), new SecurityProperties.Cors(List.of()));
		TotpSecretCipher cipher = new TotpSecretCipher(props);

		String encrypted1 = cipher.encrypt(RFC_SECRET_BASE32);
		String encrypted2 = cipher.encrypt(RFC_SECRET_BASE32);

		assertThat(encrypted1).startsWith("v1:").isNotEqualTo(encrypted2);
		assertThat(cipher.decrypt(encrypted1)).isEqualTo(RFC_SECRET_BASE32);
		assertThat(cipher.decrypt(encrypted2)).isEqualTo(RFC_SECRET_BASE32);
		assertThatThrownBy(() -> cipher.decrypt("corrupted")).isInstanceOf(IllegalStateException.class);
	}

}
