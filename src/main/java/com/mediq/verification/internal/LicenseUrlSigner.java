package com.mediq.verification.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Signs the short-lived address of one evidence file for one viewer. */
@Component
public class LicenseUrlSigner {

	static final Duration TTL = Duration.ofMinutes(15);

	private static final String ALGORITHM = "HmacSHA256";

	private final SecretKey key;

	private final Clock clock;

	public LicenseUrlSigner(@Qualifier("jwtSigningKey") SecretKey key, Clock clock) {
		this.key = key;
		this.clock = clock;
	}

	/** 15 minutes from now, but never past the retention date of the files. */
	Instant expiry(Instant purgeAt) {
		Instant expiry = clock.instant().plus(TTL);
		if (purgeAt != null && purgeAt.isBefore(expiry)) {
			expiry = purgeAt;
		}
		return Instant.ofEpochSecond(expiry.getEpochSecond());
	}

	String sign(UUID viewerId, UUID fileId, long expires) {
		String message = "mediq:license-file:v1:" + viewerId + ":" + fileId + ":" + expires;
		try {
			Mac mac = Mac.getInstance(ALGORITHM);
			mac.init(key);
			return Base64.getUrlEncoder()
				.withoutPadding()
				.encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Cannot sign license file URL", ex);
		}
	}

	boolean isValid(UUID viewerId, UUID fileId, long expires, String signature) {
		long now = clock.instant().getEpochSecond();
		if (expires <= now || expires > now + TTL.toSeconds()) {
			return false;
		}
		return MessageDigest.isEqual(sign(viewerId, fileId, expires).getBytes(StandardCharsets.US_ASCII),
				signature.getBytes(StandardCharsets.US_ASCII));
	}

}
