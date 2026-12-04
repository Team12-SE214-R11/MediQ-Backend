package com.mediq.auth.internal;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * Generates Base32 TOTP seeds, {@code otpauth://} URIs, and verifies 6-digit RFC 6238 codes using HMAC-SHA1,
 * 30-second steps, and ±1 window tolerance (NFR-04, UC-AUTH-007.1/007.2).
 */
@Component
class TotpService {

	static final int SECRET_BYTES = 20;
	static final long PERIOD_SECONDS = 30L;
	static final int DIGITS = 6;
	static final int WINDOW_STEPS = 1;

	private static final String ISSUER = "MediQ";
	private static final String HMAC_SHA1 = "HmacSHA1";
	private static final int CODE_MODULO = 1_000_000;
	private static final int MIN_BASE32_SECRET_CHARS = 16;
	private static final char[] BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
	private static final int[] BASE32_LOOKUP = buildLookupTable();
	private static final SecureRandom RANDOM = new SecureRandom();

	/** Normalizes and validates a Base32 TOTP secret (at least 16 Base32 characters / 80 bits). */
	String normalizeBase32Secret(String rawSecret) {
		if (rawSecret == null || rawSecret.isBlank()) {
			throw new IllegalArgumentException("TOTP secret must not be blank");
		}
		String normalized = rawSecret.strip().replace("=", "").toUpperCase(Locale.ROOT);
		if (normalized.length() < MIN_BASE32_SECRET_CHARS) {
			throw new IllegalArgumentException(
					"TOTP secret must be at least " + MIN_BASE32_SECRET_CHARS + " Base32 characters");
		}
		decodeBase32(normalized);
		return normalized;
	}

	/** Generates a cryptographically random 160-bit Base32 TOTP secret without padding. */
	String generateSecret() {
		byte[] bytes = new byte[SECRET_BYTES];
		RANDOM.nextBytes(bytes);
		return encodeBase32(bytes);
	}

	/** Formats a standard {@code otpauth://totp/...} URI for authenticator QR enrollment. */
	String buildOtpAuthUri(String accountLabel, String base32Secret) {
		String label = urlEncode(ISSUER + ":" + accountLabel);
		String issuer = urlEncode(ISSUER);
		return "otpauth://totp/" + label + "?secret=" + base32Secret + "&issuer=" + issuer + "&algorithm=SHA1&digits="
				+ DIGITS + "&period=" + PERIOD_SECONDS;
	}

	/** Validates a 6-digit TOTP code across [-1, 0, +1] 30-second time steps in constant time. */
	boolean verifyCode(String base32Secret, String submittedCode, Instant now) {
		if (base32Secret == null || base32Secret.isBlank() || submittedCode == null || !submittedCode.matches("^[0-9]{6}$")) {
			return false;
		}
		byte[] keyBytes = decodeBase32(base32Secret);
		long currentStep = Math.floorDiv(now.getEpochSecond(), PERIOD_SECONDS);
		byte[] submittedBytes = submittedCode.getBytes(StandardCharsets.US_ASCII);

		// Match across [-1, 0, +1] steps without short-circuiting per candidate to limit timing differences.
		boolean matched = false;
		for (int delta = -WINDOW_STEPS; delta <= WINDOW_STEPS; delta++) {
			String expected = formatCode(hotp(keyBytes, currentStep + delta));
			if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), submittedBytes)) {
				matched = true;
			}
		}
		return matched;
	}

	static String generateCodeAt(String base32Secret, Instant instant) {
		byte[] keyBytes = decodeBase32(base32Secret);
		long step = Math.floorDiv(instant.getEpochSecond(), PERIOD_SECONDS);
		return formatCode(hotp(keyBytes, step));
	}

	private static int hotp(byte[] keyBytes, long counter) {
		try {
			Mac mac = Mac.getInstance(HMAC_SHA1);
			mac.init(new SecretKeySpec(keyBytes, HMAC_SHA1));
			byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
			int offset = hash[hash.length - 1] & 0x0F;
			int binary = ((hash[offset] & 0x7F) << 24)
					| ((hash[offset + 1] & 0xFF) << 16)
					| ((hash[offset + 2] & 0xFF) << 8)
					| (hash[offset + 3] & 0xFF);
			return binary % CODE_MODULO;
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Failed to compute HMAC-SHA1 for TOTP", ex);
		}
	}

	private static String formatCode(int code) {
		return String.format(Locale.ROOT, "%06d", code);
	}

	private static String encodeBase32(byte[] data) {
		StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
		int buffer = 0;
		int bitsLeft = 0;
		for (byte b : data) {
			buffer = (buffer << 8) | (b & 0xFF);
			bitsLeft += 8;
			while (bitsLeft >= 5) {
				out.append(BASE32_ALPHABET[(buffer >> (bitsLeft - 5)) & 0x1F]);
				bitsLeft -= 5;
			}
		}
		if (bitsLeft > 0) {
			out.append(BASE32_ALPHABET[(buffer << (5 - bitsLeft)) & 0x1F]);
		}
		return out.toString();
	}

	private static byte[] decodeBase32(String base32) {
		String normalized = base32.strip().replace("=", "").toUpperCase(Locale.ROOT);
		byte[] out = new byte[(normalized.length() * 5) / 8];
		int buffer = 0;
		int bitsLeft = 0;
		int index = 0;
		for (int i = 0; i < normalized.length(); i++) {
			char ch = normalized.charAt(i);
			int value = ch < BASE32_LOOKUP.length ? BASE32_LOOKUP[ch] : -1;
			if (value < 0) {
				throw new IllegalArgumentException("Invalid Base32 character in TOTP secret");
			}
			buffer = (buffer << 5) | value;
			bitsLeft += 5;
			if (bitsLeft >= 8) {
				out[index++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xFF);
				bitsLeft -= 8;
			}
		}
		return out;
	}

	private static int[] buildLookupTable() {
		int[] table = new int[128];
		java.util.Arrays.fill(table, -1);
		for (int i = 0; i < BASE32_ALPHABET.length; i++) {
			table[BASE32_ALPHABET[i]] = i;
		}
		return table;
	}

	private static String urlEncode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

}
