package com.mediq.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import com.mediq.auth.ResendVerificationRateLimiter;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Component;

/** Redis-backed sliding-window rate limiter for {@code POST /auth/resend-verification} (UC-AUTH-002.2). */
@Component
public class RedisResendVerificationRateLimiter implements ResendVerificationRateLimiter {

	static final String KEY_PREFIX = "mediq:rate:resend:";
	static final Duration COOLDOWN = Duration.ofSeconds(60);
	static final Duration WINDOW = Duration.ofHours(1);
	static final int MAX_PER_WINDOW = 5;

	private final StringRedisTemplate redisTemplate;
	private final Clock clock;

	public RedisResendVerificationRateLimiter(StringRedisTemplate redisTemplate, Clock clock) {
		this.redisTemplate = redisTemplate;
		this.clock = clock;
	}

	/** Enforces 60-second cooldown and max 5 verification resends per hour via a Redis sorted set. */
	@Override
	public OptionalLong checkAndRecord(UUID accountId) {
		String key = KEY_PREFIX + accountId;
		long nowMs = clock.instant().toEpochMilli();
		long windowStartMs = nowMs - WINDOW.toMillis();

		ZSetOperations<String, String> zset = redisTemplate.opsForZSet();
		zset.removeRangeByScore(key, 0, windowStartMs);

		Set<ZSetOperations.TypedTuple<String>> entries = zset.rangeWithScores(key, 0, -1);
		if (entries != null && !entries.isEmpty()) {
			long retryMs = 0L;
			long oldestMs = Long.MAX_VALUE;
			long latestMs = Long.MIN_VALUE;
			for (ZSetOperations.TypedTuple<String> entry : entries) {
				Double score = entry.getScore();
				if (score == null) {
					continue;
				}
				long ts = score.longValue();
				if (ts < oldestMs) {
					oldestMs = ts;
				}
				if (ts > latestMs) {
					latestMs = ts;
				}
			}
			if (latestMs != Long.MIN_VALUE) {
				long cooldownLeftMs = (latestMs + COOLDOWN.toMillis()) - nowMs;
				if (cooldownLeftMs > 0) {
					retryMs = Math.max(retryMs, cooldownLeftMs);
				}
			}
			if (entries.size() >= MAX_PER_WINDOW && oldestMs != Long.MAX_VALUE) {
				long windowLeftMs = (oldestMs + WINDOW.toMillis()) - nowMs;
				if (windowLeftMs > 0) {
					retryMs = Math.max(retryMs, windowLeftMs);
				}
			}
			if (retryMs > 0) {
				long retrySeconds = Math.max(1L, (retryMs + 999L) / 1000L);
				return OptionalLong.of(retrySeconds);
			}
		}

		String member = nowMs + ":" + UUID.randomUUID();
		zset.add(key, member, nowMs);
		redisTemplate.expire(key, WINDOW);
		return OptionalLong.empty();
	}

}
