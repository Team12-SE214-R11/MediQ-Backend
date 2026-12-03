package com.mediq.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis-backed {@link TokenRevocationStore}. Active whenever {@link StringRedisTemplate} is present in the context.
 */
@Service
@ConditionalOnBean(StringRedisTemplate.class)
public class RedisTokenRevocationStore implements TokenRevocationStore {

	static final String JTI_KEY_PREFIX = "mediq:blacklist:jti:";

	static final String ACCOUNT_KEY_PREFIX = "mediq:revoked_account:";

	private final StringRedisTemplate redisTemplate;

	private final SecurityProperties properties;

	private final Clock clock;

	public RedisTokenRevocationStore(StringRedisTemplate redisTemplate, SecurityProperties properties, Clock clock) {
		this.redisTemplate = redisTemplate;
		this.properties = properties;
		this.clock = clock;
	}

	@Override
	public void blacklistAccessToken(String jti, Instant expiresAt) {
		if (jti == null || jti.isBlank() || expiresAt == null) {
			return;
		}
		Duration remaining = Duration.between(clock.instant(), expiresAt);
		if (remaining.isZero() || remaining.isNegative()) {
			return;
		}
		redisTemplate.opsForValue().set(JTI_KEY_PREFIX + jti, "1", remaining);
	}

	@Override
	public boolean isAccessTokenBlacklisted(String jti) {
		if (jti == null || jti.isBlank()) {
			return false;
		}
		return Boolean.TRUE.equals(redisTemplate.hasKey(JTI_KEY_PREFIX + jti));
	}

	@Override
	public void revokeAccountTokens(UUID accountId, Instant revokedAt) {
		if (accountId == null || revokedAt == null) {
			return;
		}
		redisTemplate.opsForValue()
			.set(ACCOUNT_KEY_PREFIX + accountId, Long.toString(revokedAt.toEpochMilli()),
					properties.jwt().accessTtl());
	}

	@Override
	public Optional<Instant> findAccountRevokedAt(UUID accountId) {
		if (accountId == null) {
			return Optional.empty();
		}
		String raw = redisTemplate.opsForValue().get(ACCOUNT_KEY_PREFIX + accountId);
		if (raw == null || raw.isBlank()) {
			return Optional.empty();
		}
		try {
			return Optional.of(Instant.ofEpochMilli(Long.parseLong(raw)));
		}
		catch (NumberFormatException ex) {
			return Optional.empty();
		}
	}

}
