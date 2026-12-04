package com.mediq.auth.internal;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.TwoFactorStateStore;

import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Redis implementation of {@link TwoFactorStateStore} with explicit TTLs and atomic challenge consumption. */
@Component
public class RedisTwoFactorStateStore implements TwoFactorStateStore {

	static final String SETUP_KEY_PREFIX = "mediq:2fa:setup:";
	static final String CHALLENGE_KEY_PREFIX = "mediq:2fa:challenge:";
	private static final String FIELD_ACCOUNT_ID = "accountId";
	private static final String FIELD_ATTEMPTS = "attempts";

	private final StringRedisTemplate redisTemplate;

	public RedisTwoFactorStateStore(StringRedisTemplate redisTemplate) {
		this.redisTemplate = redisTemplate;
	}

	@Override
	public void savePendingSetupSecret(UUID accountId, String encryptedSecret, Duration ttl) {
		redisTemplate.opsForValue().set(SETUP_KEY_PREFIX + accountId, encryptedSecret, ttl);
	}

	@Override
	public Optional<String> findPendingSetupSecret(UUID accountId) {
		String value = redisTemplate.opsForValue().get(SETUP_KEY_PREFIX + accountId);
		return Optional.ofNullable(value);
	}

	@Override
	public void clearPendingSetupSecret(UUID accountId) {
		redisTemplate.delete(SETUP_KEY_PREFIX + accountId);
	}

	@Override
	public void saveLoginChallenge(String challengeTokenHash, UUID accountId, Duration ttl) {
		String key = CHALLENGE_KEY_PREFIX + challengeTokenHash;
		HashOperations<String, String, String> hash = redisTemplate.opsForHash();
		hash.putAll(key, Map.of(FIELD_ACCOUNT_ID, accountId.toString(), FIELD_ATTEMPTS, "0"));
		redisTemplate.expire(key, ttl);
	}

	@Override
	public Optional<UUID> findLoginChallengeAccountId(String challengeTokenHash) {
		Object accountId = redisTemplate.opsForHash().get(CHALLENGE_KEY_PREFIX + challengeTokenHash, FIELD_ACCOUNT_ID);
		if (accountId == null) {
			return Optional.empty();
		}
		try {
			return Optional.of(UUID.fromString(accountId.toString()));
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

	@Override
	public long incrementLoginChallengeFailures(String challengeTokenHash) {
		return redisTemplate.opsForHash().increment(CHALLENGE_KEY_PREFIX + challengeTokenHash, FIELD_ATTEMPTS, 1L);
	}

	@Override
	public boolean consumeLoginChallenge(String challengeTokenHash) {
		return Boolean.TRUE.equals(redisTemplate.delete(CHALLENGE_KEY_PREFIX + challengeTokenHash));
	}

}
