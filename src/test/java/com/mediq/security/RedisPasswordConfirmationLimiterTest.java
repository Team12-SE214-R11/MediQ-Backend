package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class RedisPasswordConfirmationLimiterTest {

	private final UUID accountId = UUID.randomUUID();
	private final String key = "mediq:rate:password-confirm:" + accountId;

	@Mock
	private StringRedisTemplate redis;

	@Mock
	private ValueOperations<String, String> values;

	private RedisPasswordConfirmationLimiter limiter;

	@BeforeEach
	void setUp() {
		limiter = new RedisPasswordConfirmationLimiter(redis);
	}

	@Test
	void allowsAttemptsBelowTheLimit() {
		when(redis.opsForValue()).thenReturn(values);
		when(values.get(key)).thenReturn("4");

		assertThat(limiter.retryAfterSeconds(accountId)).isEmpty();
	}

	@Test
	void blocksAtTheLimitAndReportsTheRemainingSeconds() {
		when(redis.opsForValue()).thenReturn(values);
		when(values.get(key)).thenReturn("5");
		when(redis.getExpire(key, TimeUnit.SECONDS)).thenReturn(600L);

		assertThat(limiter.retryAfterSeconds(accountId)).isEqualTo(OptionalLong.of(600L));
	}

	@Test
	void neverReportsLessThanOneSecond() {
		when(redis.opsForValue()).thenReturn(values);
		when(values.get(key)).thenReturn("5");
		when(redis.getExpire(key, TimeUnit.SECONDS)).thenReturn(0L);

		assertThat(limiter.retryAfterSeconds(accountId)).isEqualTo(OptionalLong.of(1L));
	}

	@Test
	void firstFailureStartsTheFifteenMinuteWindow() {
		when(redis.opsForValue()).thenReturn(values);
		when(values.increment(key)).thenReturn(1L);

		limiter.recordFailure(accountId);

		verify(redis).expire(key, Duration.ofMinutes(15));
	}

	@Test
	void laterFailuresKeepTheOriginalWindow() {
		when(redis.opsForValue()).thenReturn(values);
		when(values.increment(key)).thenReturn(3L);
		when(redis.getExpire(key)).thenReturn(500L);

		limiter.recordFailure(accountId);

		verify(redis, never()).expire(any(), any(Duration.class));
	}

	@Test
	void aCounterWithoutTtlGetsOneSoItCannotBlockForever() {
		when(redis.opsForValue()).thenReturn(values);
		when(values.increment(key)).thenReturn(4L);
		when(redis.getExpire(key)).thenReturn(-1L);

		limiter.recordFailure(accountId);

		verify(redis).expire(key, Duration.ofMinutes(15));
	}

	@Test
	void resetDeletesTheCounter() {
		limiter.reset(accountId);

		verify(redis).delete(key);
	}

	@Test
	void whenRedisIsDownEveryOperationFailsOpen() {
		when(redis.opsForValue()).thenThrow(new QueryTimeoutException("redis down"));
		when(redis.delete(key)).thenThrow(new QueryTimeoutException("redis down"));

		assertThat(limiter.retryAfterSeconds(accountId)).isEmpty();
		limiter.recordFailure(accountId);
		limiter.reset(accountId);
	}

}
