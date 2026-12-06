package com.mediq.security;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis-backed {@link PasswordConfirmationLimiter}: at most {@value #MAX_ATTEMPTS} attempts without a right password
 * in a fixed {@code WINDOW} that starts at the first one. The attempt is counted with an atomic {@code INCR} before
 * the password is compared, so concurrent requests are counted one by one. If Redis is down the limiter lets the
 * request through and logs a warning, so a Redis outage never locks valid users out of changing their password.
 */
@Service
public class RedisPasswordConfirmationLimiter implements PasswordConfirmationLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisPasswordConfirmationLimiter.class);

	static final String KEY_PREFIX = "mediq:rate:password-confirm:";
	static final int MAX_ATTEMPTS = 5;
	static final Duration WINDOW = Duration.ofMinutes(15);

	private final StringRedisTemplate redisTemplate;

	public RedisPasswordConfirmationLimiter(StringRedisTemplate redisTemplate) {
		this.redisTemplate = redisTemplate;
	}

	@Override
	public OptionalLong registerAttempt(UUID accountId) {
		try {
			String key = KEY_PREFIX + accountId;
			Long attempts = redisTemplate.opsForValue().increment(key);
			if (attempts == null) {
				return OptionalLong.empty();
			}
			Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
			// A key without a TTL (first attempt, or a crash between INCR and EXPIRE) would block forever.
			if (attempts == 1L || ttl == null || ttl < 0) {
				redisTemplate.expire(key, WINDOW);
				ttl = WINDOW.toSeconds();
			}
			return attempts > MAX_ATTEMPTS ? OptionalLong.of(Math.max(1L, ttl)) : OptionalLong.empty();
		}
		catch (DataAccessException ex) {
			log.warn("Password confirmation limiter unavailable; allowing the attempt", ex);
			return OptionalLong.empty();
		}
	}

	@Override
	public void reset(UUID accountId) {
		try {
			redisTemplate.delete(KEY_PREFIX + accountId);
		}
		catch (DataAccessException ex) {
			log.warn("Password confirmation limiter unavailable; counter not cleared", ex);
		}
	}

}
