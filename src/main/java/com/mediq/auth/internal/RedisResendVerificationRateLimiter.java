package com.mediq.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;

import com.mediq.auth.ResendVerificationRateLimiter;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Redis-backed sliding-window rate limiter for {@code POST /auth/resend-verification} (UC-AUTH-002.2). */
@Component
public class RedisResendVerificationRateLimiter implements ResendVerificationRateLimiter {

	private static final String KEY_PREFIX = "mediq:rate:resend:";
	private static final Duration COOLDOWN = Duration.ofSeconds(60);
	private static final Duration WINDOW = Duration.ofHours(1);
	private static final int MAX_PER_WINDOW = 5;

	// Check and reserve a slot atomically so concurrent requests cannot both issue a token.
	// Each member is its own timestamp in milliseconds, unique because of the cooldown.
	private static final RedisScript<Long> CHECK_AND_RECORD = RedisScript.of("""
			local key = KEYS[1]
			local now = tonumber(ARGV[1])
			local cooldown = tonumber(ARGV[2])
			local window = tonumber(ARGV[3])
			local limit = tonumber(ARGV[4])

			redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
			local attempts = redis.call('ZRANGE', key, 0, -1)
			local count = #attempts
			if count > 0 then
			    local nextAllowed = tonumber(attempts[count]) + cooldown
			    if count >= limit then
			        nextAllowed = math.max(nextAllowed, tonumber(attempts[1]) + window)
			    end
			    if nextAllowed > now then
			        return math.ceil((nextAllowed - now) / 1000)
			    end
			end

			redis.call('ZADD', key, ARGV[1], ARGV[1])
			redis.call('PEXPIRE', key, window)
			return 0
			""", Long.class);

	private final StringRedisTemplate redisTemplate;
	private final Clock clock;

	public RedisResendVerificationRateLimiter(StringRedisTemplate redisTemplate, Clock clock) {
		this.redisTemplate = redisTemplate;
		this.clock = clock;
	}

	@Override
	public OptionalLong checkAndRecord(String normalizedEmail) {
		String key = KEY_PREFIX + TokenHashUtils.sha256Hex(normalizedEmail);
		long retrySeconds = redisTemplate.execute(CHECK_AND_RECORD, List.of(key), Long.toString(clock.millis()),
				Long.toString(COOLDOWN.toMillis()), Long.toString(WINDOW.toMillis()), Integer.toString(MAX_PER_WINDOW));
		return retrySeconds == 0 ? OptionalLong.empty() : OptionalLong.of(retrySeconds);
	}

}
