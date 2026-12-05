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
 * Redis-backed {@link PasswordConfirmationLimiter}: at most {@value #MAX_FAILURES} wrong passwords in a fixed
 * {@code WINDOW} that starts at the first one. If Redis is down the limiter lets the request through and logs a
 * warning, so a Redis outage never locks valid users out of changing their password.
 */
@Service
public class RedisPasswordConfirmationLimiter implements PasswordConfirmationLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisPasswordConfirmationLimiter.class);

	static final String KEY_PREFIX = "mediq:rate:password-confirm:";
	static final int MAX_FAILURES = 5;
	static final Duration WINDOW = Duration.ofMinutes(15);

	private final StringRedisTemplate redisTemplate;

	public RedisPasswordConfirmationLimiter(StringRedisTemplate redisTemplate) {
		this.redisTemplate = redisTemplate;
	}

	@Override
	public OptionalLong retryAfterSeconds(UUID accountId) {
		try {
			String key = KEY_PREFIX + accountId;
			String count = redisTemplate.opsForValue().get(key);
			if (count == null || Long.parseLong(count) < MAX_FAILURES) {
				return OptionalLong.empty();
			}
			Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
			return OptionalLong.of(ttl == null || ttl < 1 ? 1L : ttl);
		}
		catch (DataAccessException ex) {
			log.warn("Password confirmation limiter unavailable; allowing the attempt", ex);
			return OptionalLong.empty();
		}
	}

	@Override
	public void recordFailure(UUID accountId) {
		try {
			String key = KEY_PREFIX + accountId;
			Long failures = redisTemplate.opsForValue().increment(key);
			// A key without a TTL (first failure, or a crash between INCR and EXPIRE) would block forever.
			if (failures != null && (failures == 1L || redisTemplate.getExpire(key) < 0)) {
				redisTemplate.expire(key, WINDOW);
			}
		}
		catch (DataAccessException ex) {
			log.warn("Password confirmation limiter unavailable; failure not counted", ex);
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
