package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class CursorTest {

	private static final UUID ID = UUID.fromString("0b6c1f0e-8a52-4a6e-9d0f-3a1d6a2c9e11");

	private static String encoded(String text) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void roundTripKeepsMicrosecondsAndId() {
		Instant createdAt = Instant.parse("2026-12-02T08:30:00.123456Z");

		Cursor decoded = Cursor.decode(new Cursor(createdAt, ID).encode());

		assertThat(decoded.createdAt()).isEqualTo(createdAt);
		assertThat(decoded.id()).isEqualTo(ID);
	}

	/** PostgreSQL stores microseconds; finer digits would never match a stored value. */
	@Test
	void nanosecondsBeyondTheDatabasePrecisionAreDropped() {
		Cursor cursor = new Cursor(Instant.parse("2026-12-02T08:30:00.123456789Z"), ID);

		assertThat(cursor.createdAt()).isEqualTo(Instant.parse("2026-12-02T08:30:00.123456Z"));
		assertThat(Cursor.decode(cursor.encode())).isEqualTo(cursor);
	}

	@Test
	void encodedFormIsUrlSafeAndUnpadded() {
		String text = new Cursor(Instant.parse("2026-12-02T08:30:00Z"), ID).encode();

		assertThat(text).matches("[A-Za-z0-9_-]+");
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "   ", "not base64 !!", "abc" })
	void rejectsValuesThatAreNotCursors(String value) {
		assertInvalid(value);
	}

	@Test
	void rejectsWellFormedBase64WithTheWrongContent() {
		assertInvalid(encoded("no-dot-at-all"));
		assertInvalid(encoded("123." + "not-a-uuid"));
		assertInvalid(encoded("abc." + ID));
		assertInvalid(encoded("-5." + ID));
		assertInvalid(encoded("99999999999999999999." + ID));
		assertInvalid(encoded(".") + "x");
	}

	@Test
	void rejectsEquivalentButNonCanonicalSpellings() {
		assertInvalid(encoded("+5." + ID));
		assertInvalid(encoded("5." + ID.toString().toUpperCase()));
		assertInvalid(new Cursor(Instant.parse("2026-12-02T08:30:00Z"), ID).encode() + "=");
	}

	@Test
	void aCursorCannotPointBeforeTheEpoch() {
		assertThatIllegalArgumentException().isThrownBy(() -> new Cursor(Instant.parse("1969-12-31T23:59:59Z"), ID));
	}

	private static void assertInvalid(String value) {
		assertThatThrownBy(() -> Cursor.decode(value)).isInstanceOfSatisfying(AppException.class, exception -> {
			assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED);
			assertThat(exception.getErrors()).singleElement().satisfies(error -> {
				assertThat(error.field()).isEqualTo("cursor");
				assertThat(error.code()).isEqualTo(FieldErrorCode.INVALID_FORMAT);
			});
		});
	}

}
