package com.mediq.auth.internal;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.mediq.auth.WebAuthnChallengeStore;
import com.mediq.auth.dto.PasskeyChallengePurpose;

import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Redis implementation of {@link WebAuthnChallengeStore} enforcing 5-minute TTL and strict purpose binding. */
@Component
public class RedisWebAuthnChallengeStore implements WebAuthnChallengeStore {

	static final String KEY_PREFIX = "mediq:webauthn:challenge:";
	private static final String FIELD_PURPOSE = "purpose";
	private static final String FIELD_ACCOUNT_ID = "accountId";
	private static final String FIELD_RP_ID = "rpId";

	private final StringRedisTemplate redisTemplate;

	public RedisWebAuthnChallengeStore(StringRedisTemplate redisTemplate) {
		this.redisTemplate = redisTemplate;
	}

	/** Stores WebAuthn challenge metadata in Redis with a 5-minute expiration window. */
	@Override
	public void saveChallenge(String challengeHash, PasskeyChallengePurpose purpose, UUID accountId, String rpId,
			Duration ttl) {
		String key = KEY_PREFIX + challengeHash;
		Map<String, String> fields = new HashMap<>();
		fields.put(FIELD_PURPOSE, purpose.name());
		fields.put(FIELD_RP_ID, rpId);
		if (accountId != null) {
			fields.put(FIELD_ACCOUNT_ID, accountId.toString());
		}
		redisTemplate.opsForHash().putAll(key, fields);
		redisTemplate.expire(key, ttl);
	}

	/** Verifies purpose, RP ID, and account binding before atomically deleting the challenge key. */
	@Override
	public boolean consumeChallenge(String challengeHash, PasskeyChallengePurpose expectedPurpose,
			UUID expectedAccountId, String expectedRpId) {
		String key = KEY_PREFIX + challengeHash;
		HashOperations<String, String, String> hash = redisTemplate.opsForHash();
		Map<String, String> stored = hash.entries(key);
		if (stored.isEmpty()) {
			return false;
		}
		if (!expectedPurpose.name().equals(stored.get(FIELD_PURPOSE))) {
			return false;
		}
		if (!expectedRpId.equals(stored.get(FIELD_RP_ID))) {
			return false;
		}
		if (expectedPurpose == PasskeyChallengePurpose.REGISTER) {
			if (expectedAccountId == null || !expectedAccountId.toString().equals(stored.get(FIELD_ACCOUNT_ID))) {
				return false;
			}
		}
		return Boolean.TRUE.equals(redisTemplate.delete(key));
	}

}
