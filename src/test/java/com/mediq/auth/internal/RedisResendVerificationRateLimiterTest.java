package com.mediq.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

@ExtendWith(MockitoExtension.class)
class RedisResendVerificationRateLimiterTest {

	private static final Instant NOW = Instant.parse("2026-12-03T06:00:00Z");

	@Mock
	private StringRedisTemplate redisTemplate;

	@Mock
	private ZSetOperations<String, String> zset;

	private RedisResendVerificationRateLimiter limiter;

	@BeforeEach
	void setUp() {
		when(redisTemplate.opsForZSet()).thenReturn(zset);
		limiter = new RedisResendVerificationRateLimiter(redisTemplate, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	void allowsFirstAttemptAndSetsWindowTtl() {
		UUID accountId = UUID.randomUUID();
		when(zset.rangeWithScores("mediq:rate:resend:" + accountId, 0, -1)).thenReturn(Set.of());

		OptionalLong result = limiter.checkAndRecord(accountId);

		assertThat(result).isEmpty();
		verify(zset).add(eq("mediq:rate:resend:" + accountId), anyString(), eq((double) NOW.toEpochMilli()));
		verify(redisTemplate).expire("mediq:rate:resend:" + accountId, Duration.ofHours(1));
	}

	@Test
	void rejectsAttemptWithinCooldownWithRemainingSeconds() {
		UUID accountId = UUID.randomUUID();
		double sent25SecondsAgo = NOW.minusSeconds(25).toEpochMilli();
		when(zset.rangeWithScores("mediq:rate:resend:" + accountId, 0, -1))
			.thenReturn(Set.of(new DefaultTypedTuple<>("t1", sent25SecondsAgo)));

		OptionalLong result = limiter.checkAndRecord(accountId);

		assertThat(result).hasValue(35L);
		verify(zset, org.mockito.Mockito.never()).add(anyString(), anyString(), anyDouble());
	}

	@Test
	void rejectsSixthAttemptWithinOneHourEvenAfterCooldown() {
		UUID accountId = UUID.randomUUID();
		double oldest = NOW.minus(Duration.ofMinutes(50)).toEpochMilli();
		double latest = NOW.minus(Duration.ofMinutes(2)).toEpochMilli();
		Set<ZSetOperations.TypedTuple<String>> fiveAttempts = Set.of(
				new DefaultTypedTuple<>("1", oldest),
				new DefaultTypedTuple<>("2", (double) NOW.minus(Duration.ofMinutes(40)).toEpochMilli()),
				new DefaultTypedTuple<>("3", (double) NOW.minus(Duration.ofMinutes(30)).toEpochMilli()),
				new DefaultTypedTuple<>("4", (double) NOW.minus(Duration.ofMinutes(20)).toEpochMilli()),
				new DefaultTypedTuple<>("5", latest));
		when(zset.rangeWithScores("mediq:rate:resend:" + accountId, 0, -1)).thenReturn(fiveAttempts);

		OptionalLong result = limiter.checkAndRecord(accountId);

		assertThat(result).hasValue(600L);
	}

}
