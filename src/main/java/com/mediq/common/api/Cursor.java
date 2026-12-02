package com.mediq.common.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * A position in a list ordered by {@code (createdAt, id)}: the last item the client has seen (SRS 3.1.4.3, NFR-01.3).
 * The id breaks ties between rows created at the same instant, so no row is repeated or skipped between pages.
 *
 * <p>The wire form is opaque to clients ({@link #encode()}). It keeps microseconds, the precision of PostgreSQL
 * {@code timestamptz}; compare against the database value, never against a Java-side sort, because PostgreSQL and
 * {@link UUID#compareTo} order UUIDs differently.
 *
 * @param createdAt time of the last item, truncated to microseconds, not before the epoch
 * @param id id of the last item
 */
public record Cursor(Instant createdAt, UUID id) {

	/** Name of the query parameter, reported in {@code errors[].field} when a cursor is rejected. */
	public static final String PARAMETER = "cursor";

	public Cursor {
		Objects.requireNonNull(createdAt, "createdAt");
		Objects.requireNonNull(id, "id");
		if (createdAt.isBefore(Instant.EPOCH)) {
			throw new IllegalArgumentException("A cursor cannot point before 1970: " + createdAt);
		}
		createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
	}

	/** URL-safe text without padding: microseconds since the epoch, a dot, then the id. */
	public String encode() {
		long micros = Math.addExact(Math.multiplyExact(createdAt.getEpochSecond(), 1_000_000L),
				createdAt.getNano() / 1_000L);
		return Base64.getUrlEncoder()
			.withoutPadding()
			.encodeToString((micros + "." + id).getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Reads a cursor that {@link #encode()} produced. Anything else, including a re-spelled but equivalent value,
	 * is rejected so that clients cannot depend on the format.
	 *
	 * @throws AppException 422 {@code VALIDATION_FAILED} on the {@code cursor} field
	 */
	public static Cursor decode(String value) {
		try {
			String text = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
			int dot = text.indexOf('.');
			long micros = Long.parseLong(text.substring(0, dot));
			Cursor cursor = new Cursor(
					Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L), Math.floorMod(micros, 1_000_000L) * 1_000L),
					UUID.fromString(text.substring(dot + 1)));
			if (!cursor.encode().equals(value)) {
				throw new IllegalArgumentException("Not the canonical form");
			}
			return cursor;
		}
		catch (RuntimeException exception) {
			throw AppException.validation(PARAMETER, FieldErrorCode.INVALID_FORMAT);
		}
	}

}
