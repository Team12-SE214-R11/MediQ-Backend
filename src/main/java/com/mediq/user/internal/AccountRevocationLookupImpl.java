package com.mediq.user.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountStatus;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Database fallback for {@code JwtBlacklistFilter} when Redis does not cache a revocation cutoff (NFR-04.6),
 * backed by a short-lived Redis cache to avoid querying PostgreSQL on every authenticated request.
 */
@Component
public class AccountRevocationLookupImpl implements AccountRevocationLookup {

	static final String CACHE_KEY_PREFIX = "mediq:auth_state:";
	static final Duration CACHE_TTL = Duration.ofSeconds(30);

	private final AccountRepository accountRepository;
	private final StringRedisTemplate redisTemplate;

	public AccountRevocationLookupImpl(AccountRepository accountRepository) {
		this(accountRepository, null);
	}

	@Autowired
	public AccountRevocationLookupImpl(AccountRepository accountRepository, StringRedisTemplate redisTemplate) {
		this.accountRepository = accountRepository;
		this.redisTemplate = redisTemplate;
	}

	/** Reads cached or live DB account status and {@code tokenValidAfter} cutoff for stateless token validation. */
	@Override
	@Transactional(readOnly = true)
	public Optional<AccountAuthState> findAuthState(UUID accountId) {
		if (redisTemplate != null) {
			Optional<AccountAuthState> cached = readCachedState(accountId);
			if (cached != null) {
				return cached;
			}
		}

		Optional<AccountAuthState> loaded = accountRepository.findById(accountId)
			.map(account -> new AccountAuthState(account.getStatus() == AccountStatus.ACTIVE,
					account.getTokenValidAfter()));

		if (redisTemplate != null && loaded.isPresent()) {
			redisTemplate.opsForValue().set(cacheKey(accountId), serialize(loaded.get()), CACHE_TTL);
		}
		return loaded;
	}

	/** Removes the cached auth state after an account revocation or suspension update. */
	public void evict(UUID accountId) {
		if (redisTemplate != null) {
			redisTemplate.delete(cacheKey(accountId));
		}
	}

	private Optional<AccountAuthState> readCachedState(UUID accountId) {
		String raw = redisTemplate.opsForValue().get(cacheKey(accountId));
		if (raw == null) {
			return null;
		}
		int separator = raw.indexOf('|');
		if (separator <= 0) {
			redisTemplate.delete(cacheKey(accountId));
			return null;
		}
		String activeFlag = raw.substring(0, separator);
		if (!"1".equals(activeFlag) && !"0".equals(activeFlag)) {
			redisTemplate.delete(cacheKey(accountId));
			return null;
		}
		String cutoffText = raw.substring(separator + 1);
		try {
			Instant cutoff = cutoffText.isEmpty() ? null : Instant.ofEpochMilli(Long.parseLong(cutoffText));
			return Optional.of(new AccountAuthState("1".equals(activeFlag), cutoff));
		}
		catch (NumberFormatException ex) {
			redisTemplate.delete(cacheKey(accountId));
			return null;
		}
	}

	private static String serialize(AccountAuthState state) {
		String activeFlag = state.active() ? "1" : "0";
		String cutoffText = state.tokenValidAfter() != null ? Long.toString(state.tokenValidAfter().toEpochMilli()) : "";
		return activeFlag + "|" + cutoffText;
	}

	private static String cacheKey(UUID accountId) {
		return CACHE_KEY_PREFIX + accountId;
	}

}
