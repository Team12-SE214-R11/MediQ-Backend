package com.mediq.auth.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Generates cryptographic one-time tokens (32-byte Base64URL) and computes SHA-256 hex digests. */
public final class TokenHashUtils {

	private static final int TOKEN_BYTE_LENGTH = 32;
	private static final SecureRandom SECURE_RANDOM = new SecureRandom();
	private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
	private static final HexFormat HEX = HexFormat.of();

	private TokenHashUtils() {
	}

	/** Generates a URL-safe random 256-bit token string (43 characters, unpadded). */
	public static String generateOneTimeToken() {
		byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
		SECURE_RANDOM.nextBytes(bytes);
		return BASE64_URL.encodeToString(bytes);
	}

	/** Returns the lowercase 64-character SHA-256 hex digest matching database {@code CHAR(64)} columns. */
	public static String sha256Hex(String rawToken) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HEX.formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
		}
	}

}
