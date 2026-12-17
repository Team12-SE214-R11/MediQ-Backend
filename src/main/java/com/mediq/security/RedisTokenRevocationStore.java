package com.mediq.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup.AccountAuthState;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis-backed {@link TokenRevocationStore}. Registered unconditionally as a {@link Service} so {@code @ComponentScan}
 * does not evaluate {@code @ConditionalOnBean(StringRedisTemplate.class)} before Redis auto-configuration runs.
 */
@Service
public class RedisTokenRevocationStore implements TokenRevocationStore {

	static final String JTI_KEY_PREFIX = "mediq:blacklist:jti:";

	static final String TOKEN_VALID_AFTER_KEY_PREFIX = "mediq:token_valid_after:";

	static final String NO_CUTOFF_VALUE = "NONE";

	static final String INACTIVE_VALUE = "INACTIVE";

	private static final String INACTIVE_PREFIX = INACTIVE_VALUE + "|";

	private static final String ROLE_SEPARATOR = "|";

	private final StringRedisTemplate redisTemplate;

	private final SecurityProperties properties;

	private final Clock clock;

	/** Creates a Redis token revocation and {@code token_valid_after} cache store. */
	public RedisTokenRevocationStore(StringRedisTemplate redisTemplate, SecurityProperties properties, Clock clock) {
		this.redisTemplate = redisTemplate;
		this.properties = properties;
		this.clock = clock;
	}

	/** Stores a logged-out Access Token {@code jti} in Redis until it naturally expires. */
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

	/** Checks whether the Access Token {@code jti} is blacklisted in Redis. */
	@Override
	public boolean isAccessTokenBlacklisted(String jti) {
		if (jti == null || jti.isBlank()) {
			return false;
		}
		return Boolean.TRUE.equals(redisTemplate.hasKey(JTI_KEY_PREFIX + jti));
	}

	/** Writes {@code mediq:token_valid_after:{id}} in Redis, caching both cutoff timestamps and absence ({@code NONE}). */
	@Override
	public void cacheAuthState(UUID accountId, AccountAuthState authState) {
		if (accountId == null || authState == null) {
			return;
		}
		redisTemplate.opsForValue()
			.set(TOKEN_VALID_AFTER_KEY_PREFIX + accountId, serialize(authState), properties.jwt().accessTtl());
	}

	/** Writes {@code mediq:token_valid_after:{id}} only if absent ({@code SET NX}) with the given short TTL. */
	@Override
	public void cacheAuthStateIfAbsent(UUID accountId, AccountAuthState authState, Duration ttl) {
		if (accountId == null || authState == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
			return;
		}
		redisTemplate.opsForValue()
			.setIfAbsent(TOKEN_VALID_AFTER_KEY_PREFIX + accountId, serialize(authState), ttl);
	}

	/** Reads {@code mediq:token_valid_after:{id}} from Redis, returning empty on cache miss or malformed values. */
	@Override
	public Optional<AccountAuthState> findCachedAuthState(UUID accountId) {
		if (accountId == null) {
			return Optional.empty();
		}
		String raw = redisTemplate.opsForValue().get(TOKEN_VALID_AFTER_KEY_PREFIX + accountId);
		if (raw == null || raw.isBlank()) {
			return Optional.empty();
		}
		return deserialize(raw);
	}

	private static String serialize(AccountAuthState authState) {
		if (!authState.active()) {
			return authState.tokenValidAfter() == null
					? INACTIVE_VALUE
					: INACTIVE_PREFIX + authState.tokenValidAfter().toEpochMilli();
		}
		String cutoff = authState.tokenValidAfter() == null
				? NO_CUTOFF_VALUE
				: Long.toString(authState.tokenValidAfter().toEpochMilli());
		return authState.role() == null ? cutoff : cutoff + ROLE_SEPARATOR + authState.role().name();
	}

	/**
	 * An active value written before the role was cached has no role. It is reported as a cache miss, so the state
	 * is read from the database instead of being trusted or refused.
	 */
	private static Optional<AccountAuthState> deserialize(String raw) {
		if (INACTIVE_VALUE.equals(raw)) {
			return Optional.of(new AccountAuthState(false, null));
		}
		if (raw.startsWith(INACTIVE_PREFIX)) {
			return parseEpochMillis(raw.substring(INACTIVE_PREFIX.length()))
				.map(cutoff -> new AccountAuthState(false, cutoff));
		}
		int separator = raw.indexOf(ROLE_SEPARATOR);
		if (separator < 0) {
			return Optional.empty();
		}
		Role role;
		try {
			role = Role.valueOf(raw.substring(separator + 1));
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
		String cutoff = raw.substring(0, separator);
		if (NO_CUTOFF_VALUE.equals(cutoff)) {
			return Optional.of(new AccountAuthState(true, null, role));
		}
		return parseEpochMillis(cutoff).map(instant -> new AccountAuthState(true, instant, role));
	}

	private static Optional<Instant> parseEpochMillis(String raw) {
		try {
			return Optional.of(Instant.ofEpochMilli(Long.parseLong(raw)));
		}
		catch (NumberFormatException ex) {
			return Optional.empty();
		}
	}

}
