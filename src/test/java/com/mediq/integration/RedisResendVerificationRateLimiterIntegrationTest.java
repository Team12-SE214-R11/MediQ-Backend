package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.mediq.auth.internal.RedisResendVerificationRateLimiter;
import com.mediq.auth.internal.TokenHashUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest;
import org.springframework.data.redis.core.StringRedisTemplate;

@DataRedisTest
class RedisResendVerificationRateLimiterIntegrationTest {

	private static final Instant START = Instant.parse("2026-12-03T06:00:00Z");

	@Autowired
	private StringRedisTemplate redis;

	private final String email = UUID.randomUUID() + "@example.test";
	private final String key = "mediq:rate:resend:" + TokenHashUtils.sha256Hex(email);

	@AfterEach
	void cleanUp() {
		redis.delete(key);
	}

	@Test
	void roundsUpRemainingCooldownWithoutExtendingItOnRejection() {
		assertThat(attemptAt(0)).isEmpty();
		assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(1L, 3600L);
		assertThat(attemptAt(25_000)).hasValue(35);
		assertThat(attemptAt(59_999)).hasValue(1);
		assertThat(attemptAt(60_000)).isEmpty();
		assertThat(redis.opsForZSet().size(key)).isEqualTo(2);
	}

	@Test
	void releasesSlotsOneHourAfterEachAcceptedAttempt() {
		for (int i = 0; i < 5; i++) {
			assertThat(attemptAt(i * 60_000L)).isEmpty();
		}
		assertThat(attemptAt(240_001)).hasValue(3360);
		assertThat(attemptAt(300_000)).hasValue(3300);
		assertThat(attemptAt(3_599_999)).hasValue(1);
		assertThat(attemptAt(3_600_000)).isEmpty();
		assertThat(attemptAt(3_600_001)).hasValue(60);
		assertThat(redis.opsForZSet().size(key)).isEqualTo(5);
	}

	@Test
	void cooldownStillAppliesWhenTheOldestOfFiveAttemptsExpiresSooner() {
		for (int i = 0; i < 4; i++) {
			assertThat(attemptAt(i * 60_000L)).isEmpty();
		}
		assertThat(attemptAt(3_590_000)).isEmpty();
		assertThat(attemptAt(3_591_000)).hasValue(59);
		assertThat(attemptAt(3_600_000)).hasValue(50);
		assertThat(attemptAt(3_650_000)).isEmpty();
	}

	@Test
	void concurrentRequestsReserveOnlyOneSlot() throws Exception {
		int parallel = 8;
		var start = new CyclicBarrier(parallel);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<OptionalLong>> results = new ArrayList<>();
			for (int i = 0; i < parallel; i++) {
				results.add(executor.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					return attemptAt(0);
				}));
			}
			List<OptionalLong> waits = new ArrayList<>();
			for (var result : results) {
				waits.add(result.get(10, TimeUnit.SECONDS));
			}
			assertThat(waits).containsOnlyOnce(OptionalLong.empty())
				.containsOnly(OptionalLong.empty(), OptionalLong.of(60));
		}
	}

	private OptionalLong attemptAt(long elapsedMillis) {
		Clock clock = Clock.fixed(START.plusMillis(elapsedMillis), ZoneOffset.UTC);
		return new RedisResendVerificationRateLimiter(redis, clock).checkAndRecord(email);
	}

}
