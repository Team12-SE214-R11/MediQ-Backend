package com.mediq.content.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class ImagePreviewSigner {

	private static final Duration TTL = Duration.ofMinutes(15);
	private static final String ALGORITHM = "HmacSHA256";

	private final SecretKey key;
	private final Clock clock;

	public ImagePreviewSigner(@Qualifier("jwtSigningKey") SecretKey key, Clock clock) {
		this.key = key;
		this.clock = clock;
	}

	public long expiresAt() {
		return clock.instant().plus(TTL).getEpochSecond();
	}

	public String sign(UUID uploaderId, UUID imageId, String variant, long expires) {
		String message = "mediq:image-preview:v1:" + uploaderId + ":" + imageId + ":" + variant + ":" + expires;
		try {
			Mac mac = Mac.getInstance(ALGORITHM);
			mac.init(key);
			return Base64.getUrlEncoder().withoutPadding()
				.encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Cannot sign image preview", ex);
		}
	}

	public boolean isValid(UUID uploaderId, UUID imageId, String variant, long expires, String signature) {
		long now = clock.instant().getEpochSecond();
		if (expires <= now || expires > now + TTL.toSeconds() || signature.length() != 43) {
			return false;
		}
		String expected = sign(uploaderId, imageId, variant, expires);
		return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
				signature.getBytes(StandardCharsets.US_ASCII));
	}

}
