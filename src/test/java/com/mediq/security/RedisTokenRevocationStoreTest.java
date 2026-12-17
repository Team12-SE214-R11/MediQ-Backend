package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class RedisTokenRevocationStoreTest {

	private static final Instant FIXED_NOW = Instant.parse("2026-12-03T08:00:00Z");

	private static SecurityProperties properties() {
		return new SecurityProperties(
				new SecurityProperties.Jwt("0123456789abcdef0123456789abcdef", Duration.ofMinutes(15),
						Duration.ofDays(7)),
				new SecurityProperties.Cookie(false), new SecurityProperties.Cors(List.of()));
	}

	@Test
	@SuppressWarnings("unchecked")
	void storesBlacklistedJtiWithRemainingTtl() {
		StringRedisTemplate redis = mock(StringRedisTemplate.class);
		ValueOperations<String, String> ops = mock(ValueOperations.class);
		when(redis.opsForValue()).thenReturn(ops);
		RedisTokenRevocationStore store = new RedisTokenRevocationStore(redis, properties(),
				Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

		Instant expiresAt = FIXED_NOW.plus(Duration.ofMinutes(7));
		store.blacklistAccessToken("jti-123", expiresAt);

		verify(ops).set(RedisTokenRevocationStore.JTI_KEY_PREFIX + "jti-123", "1", Duration.ofMinutes(7));
	}

	@Test
	void skipsStoringAlreadyExpiredAccessToken() {
		StringRedisTemplate redis = mock(StringRedisTemplate.class);
		RedisTokenRevocationStore store = new RedisTokenRevocationStore(redis, properties(),
				Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

		store.blacklistAccessToken("jti-expired", FIXED_NOW);
		store.blacklistAccessToken("jti-past", FIXED_NOW.minusSeconds(10));

		verifyNoInteractions(redis);
	}

	@Test
	void checksBlacklistedJtiKey() {
		StringRedisTemplate redis = mock(StringRedisTemplate.class);
		when(redis.hasKey(RedisTokenRevocationStore.JTI_KEY_PREFIX + "jti-abc")).thenReturn(Boolean.TRUE);
		RedisTokenRevocationStore store = new RedisTokenRevocationStore(redis, properties(),
				Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

		assertThat(store.isAccessTokenBlacklisted("jti-abc")).isTrue();
		assertThat(store.isAccessTokenBlacklisted("jti-other")).isFalse();
	}

	@Test
	@SuppressWarnings("unchecked")
	void storesAndReadsAccountTokenValidAfterAndAbsenceInRedis() {
		StringRedisTemplate redis = mock(StringRedisTemplate.class);
		ValueOperations<String, String> ops = mock(ValueOperations.class);
		when(redis.opsForValue()).thenReturn(ops);
		RedisTokenRevocationStore store = new RedisTokenRevocationStore(redis, properties(),
				Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

		UUID accountId = UUID.randomUUID();
		store.cacheAuthState(accountId, new AccountRevocationLookup.AccountAuthState(true, FIXED_NOW, Role.NORMAL_USER));

		verify(ops).set(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId,
				FIXED_NOW.toEpochMilli() + "|NORMAL_USER", Duration.ofMinutes(15));

		store.cacheAuthStateIfAbsent(accountId, new AccountRevocationLookup.AccountAuthState(true, null, Role.NORMAL_USER),
				Duration.ofSeconds(30));
		verify(ops).setIfAbsent(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId,
				RedisTokenRevocationStore.NO_CUTOFF_VALUE + "|NORMAL_USER", Duration.ofSeconds(30));

		when(ops.get(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId))
			.thenReturn(FIXED_NOW.toEpochMilli() + "|VERIFIED_DOCTOR");
		assertThat(store.findCachedAuthState(accountId))
			.contains(new AccountRevocationLookup.AccountAuthState(true, FIXED_NOW, Role.VERIFIED_DOCTOR));

		// Negative-cache active account without cutoff ("NONE") and inactive account ("INACTIVE|<ms>").
		store.cacheAuthState(accountId, new AccountRevocationLookup.AccountAuthState(true, null, Role.NORMAL_USER));
		verify(ops).set(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId,
				RedisTokenRevocationStore.NO_CUTOFF_VALUE + "|NORMAL_USER", Duration.ofMinutes(15));

		when(ops.get(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId))
			.thenReturn(RedisTokenRevocationStore.NO_CUTOFF_VALUE + "|NORMAL_USER");
		assertThat(store.findCachedAuthState(accountId))
			.contains(new AccountRevocationLookup.AccountAuthState(true, null, Role.NORMAL_USER));

		// A value of the old format has no role: a cache miss, so the database is asked again.
		for (String legacy : List.of(RedisTokenRevocationStore.NO_CUTOFF_VALUE,
				Long.toString(FIXED_NOW.toEpochMilli()))) {
			when(ops.get(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId)).thenReturn(legacy);
			assertThat(store.findCachedAuthState(accountId)).isEmpty();
		}

		store.cacheAuthState(accountId, new AccountRevocationLookup.AccountAuthState(false, FIXED_NOW));
		verify(ops).set(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId,
				"INACTIVE|" + FIXED_NOW.toEpochMilli(), Duration.ofMinutes(15));

		when(ops.get(RedisTokenRevocationStore.TOKEN_VALID_AFTER_KEY_PREFIX + accountId))
			.thenReturn("INACTIVE|" + FIXED_NOW.toEpochMilli());
		assertThat(store.findCachedAuthState(accountId))
			.contains(new AccountRevocationLookup.AccountAuthState(false, FIXED_NOW));
	}

}
