package com.mediq.auth.internal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.mediq.security.SecurityProperties;

import org.springframework.stereotype.Component;

/**
 * Encrypts and decrypts TOTP secrets at rest using AES-256-GCM (DDL {@code accounts.totp_secret}) with a
 * domain-separated key derived from the configured environment JWT secret.
 */
@Component
class TotpSecretCipher {

	private static final String VERSION_PREFIX = "v1:";
	private static final String AES_GCM = "AES/GCM/NoPadding";
	private static final String KEY_DERIVATION_DOMAIN = "mediq-totp-secret-encryption-v1";
	private static final int IV_BYTES = 12;
	private static final int TAG_BITS = 128;
	private static final SecureRandom RANDOM = new SecureRandom();

	private final SecretKey aesKey;

	TotpSecretCipher(SecurityProperties properties) {
		this.aesKey = deriveAesKey(properties.jwt().secret());
	}

	/** Encrypts a Base32 TOTP secret with AES-256-GCM and a fresh 12-byte random IV. */
	String encrypt(String plainBase32Secret) {
		try {
			byte[] iv = new byte[IV_BYTES];
			RANDOM.nextBytes(iv);
			Cipher cipher = Cipher.getInstance(AES_GCM);
			cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
			byte[] ciphertext = cipher.doFinal(plainBase32Secret.getBytes(StandardCharsets.UTF_8));
			byte[] combined = ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array();
			return VERSION_PREFIX + Base64.getEncoder().encodeToString(combined);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Failed to encrypt TOTP secret", ex);
		}
	}

	/** Decrypts a {@code v1:} AES-256-GCM TOTP secret back to its Base32 string. */
	String decrypt(String storedValue) {
		if (storedValue == null || !storedValue.startsWith(VERSION_PREFIX)) {
			throw new IllegalStateException("Unsupported TOTP secret ciphertext format");
		}
		try {
			byte[] combined = Base64.getDecoder().decode(storedValue.substring(VERSION_PREFIX.length()));
			if (combined.length <= IV_BYTES) {
				throw new IllegalStateException("Corrupted TOTP secret ciphertext");
			}
			byte[] iv = new byte[IV_BYTES];
			byte[] ciphertext = new byte[combined.length - IV_BYTES];
			System.arraycopy(combined, 0, iv, 0, IV_BYTES);
			System.arraycopy(combined, IV_BYTES, ciphertext, 0, ciphertext.length);

			Cipher cipher = Cipher.getInstance(AES_GCM);
			cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
			return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
		}
		catch (GeneralSecurityException | IllegalArgumentException ex) {
			throw new IllegalStateException("Failed to decrypt TOTP secret", ex);
		}
	}

	private static SecretKey deriveAesKey(String masterSecret) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(masterSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			byte[] keyBytes = mac.doFinal(KEY_DERIVATION_DOMAIN.getBytes(StandardCharsets.UTF_8));
			return new SecretKeySpec(keyBytes, "AES");
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Failed to derive TOTP encryption key", ex);
		}
	}

}
