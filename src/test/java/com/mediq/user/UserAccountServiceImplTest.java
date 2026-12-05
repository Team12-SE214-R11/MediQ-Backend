package com.mediq.user;

import com.mediq.user.entity.Account;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.internal.AccountRevocationLookupImpl;
import com.mediq.user.internal.UserAccountServiceImpl;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class UserAccountServiceImplTest {

	private static final Instant NOW = Instant.parse("2026-12-03T06:00:00Z");

	@Mock
	private AccountRepository accountRepository;

	@Test
	void registerNormalUserTranslatesEmailAndUsernameUniqueConstraintViolations() {
		UserAccountServiceImpl service = new UserAccountServiceImpl(accountRepository, Clock.fixed(NOW, ZoneOffset.UTC));

		DataIntegrityViolationException emailDuplicate = new DataIntegrityViolationException("duplicate",
				new ConstraintViolationException("uq", new SQLException("dup"), "uq_accounts_email_active"));
		when(accountRepository.saveAndFlush(any(Account.class))).thenThrow(emailDuplicate);

		assertThatThrownBy(() -> service.registerNormalUser("a@example.test", "user1", "User One", "hash"))
			.isInstanceOf(AccountConflictException.class)
			.extracting(ex -> ((AccountConflictException) ex).getField())
			.isEqualTo(AccountConflictException.ConflictField.EMAIL);

		DataIntegrityViolationException usernameDuplicate = new DataIntegrityViolationException("duplicate",
				new ConstraintViolationException("uq", new SQLException("dup"), "uq_accounts_username_active"));
		when(accountRepository.saveAndFlush(any(Account.class))).thenThrow(usernameDuplicate);

		assertThatThrownBy(() -> service.registerNormalUser("b@example.test", "user1", "User One", "hash"))
			.isInstanceOf(AccountConflictException.class)
			.extracting(ex -> ((AccountConflictException) ex).getField())
			.isEqualTo(AccountConflictException.ConflictField.USERNAME);
	}

	@Test
	void accountRevocationLookupReportsActiveFlagAndTokenCutoff() {
		AccountRevocationLookupImpl lookup = new AccountRevocationLookupImpl(accountRepository);
		UUID id = UUID.randomUUID();

		Account active = Account.createNormalUser("u@example.test", "user1", "User", "hash", NOW);
		Instant cutoff = NOW.plusSeconds(30);
		ReflectionTestUtils.setField(active, "tokenValidAfter", cutoff);
		when(accountRepository.findById(id)).thenReturn(Optional.of(active));

		Optional<AccountRevocationLookup.AccountAuthState> activeState = lookup.findAuthState(id);
		assertThat(activeState).contains(new AccountRevocationLookup.AccountAuthState(true, cutoff));

		ReflectionTestUtils.setField(active, "status", AccountStatus.SUSPENDED);
		Optional<AccountRevocationLookup.AccountAuthState> suspendedState = lookup.findAuthState(id);
		assertThat(suspendedState).contains(new AccountRevocationLookup.AccountAuthState(false, cutoff));
	}

	@Test
	void recordFailedLoginAttemptLocksAccountAtFifthConsecutiveFailureAndResetsAfterSuccessOrExpiry() {
		UserAccountServiceImpl service = new UserAccountServiceImpl(accountRepository, Clock.fixed(NOW, ZoneOffset.UTC));
		UUID id = UUID.randomUUID();
		Account account = Account.createNormalUser("u@example.test", "user1", "User", "hash", NOW.minusSeconds(600));
		when(accountRepository.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(account));

		for (int i = 1; i <= 4; i++) {
			Optional<Instant> lockedUntil = service.recordFailedLoginAttempt(id);
			assertThat(lockedUntil).isEmpty();
			assertThat(account.getFailedLoginCount()).isEqualTo((short) i);
		}

		Optional<Instant> fifthLock = service.recordFailedLoginAttempt(id);
		assertThat(fifthLock).contains(NOW.plus(Duration.ofMinutes(15)));
		assertThat(account.getFailedLoginCount()).isEqualTo((short) 5);
		assertThat(account.isLoginLockedAt(NOW)).isTrue();

		// Expired lock starts a fresh failure window rather than immediately relocking on first mistake.
		ReflectionTestUtils.setField(account, "lockedUntil", NOW.minusSeconds(1));
		Optional<Instant> afterExpiry = service.recordFailedLoginAttempt(id);
		assertThat(afterExpiry).isEmpty();
		assertThat(account.getFailedLoginCount()).isEqualTo((short) 1);

		service.clearLoginFailures(id);
		assertThat(account.getFailedLoginCount()).isZero();
		assertThat(account.getLockedUntil()).isNull();
	}

	@Test
	void updatePasswordHashReplacesHashAndOptionallyClearsLockoutState() {
		UserAccountServiceImpl service = new UserAccountServiceImpl(accountRepository, Clock.fixed(NOW, ZoneOffset.UTC));
		UUID id = UUID.randomUUID();
		Account account = Account.createNormalUser("u@example.test", "user1", "User", "old-hash", NOW.minusSeconds(60));
		ReflectionTestUtils.setField(account, "failedLoginCount", (short) 5);
		ReflectionTestUtils.setField(account, "lockedUntil", NOW.plusSeconds(300));
		when(accountRepository.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(account));

		service.updatePasswordHash(id, "new-hash", false);
		assertThat(account.getPasswordHash()).isEqualTo("new-hash");
		assertThat(account.getFailedLoginCount()).isEqualTo((short) 5);

		service.updatePasswordHash(id, "reset-hash", true);
		assertThat(account.getPasswordHash()).isEqualTo("reset-hash");
		assertThat(account.getFailedLoginCount()).isZero();
		assertThat(account.getLockedUntil()).isNull();
	}

	@Test
	void enableAndDisableTwoFactorUpdateFlagAndSecretState() {
		UserAccountServiceImpl service = new UserAccountServiceImpl(accountRepository, Clock.fixed(NOW, ZoneOffset.UTC));
		UUID id = UUID.randomUUID();
		Account account = Account.createNormalUser("u@example.test", "user1", "User", "hash", NOW.minusSeconds(60));
		when(accountRepository.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(account));

		service.enableTwoFactor(id, "v1:encrypted-secret");
		assertThat(account.isTwoFactorEnabled()).isTrue();
		assertThat(account.getTotpSecret()).isEqualTo("v1:encrypted-secret");

		service.disableTwoFactor(id);
		assertThat(account.isTwoFactorEnabled()).isFalse();
		assertThat(account.getTotpSecret()).isNull();
	}

	@Test
	void updatePasswordHashWithRevokeAndSuspendRecordTokenCutoffInDbAndRedis() {
		TokenRevocationStore revocationStore = mock(TokenRevocationStore.class);
		StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
		AccountRevocationLookupImpl lookup = new AccountRevocationLookupImpl(accountRepository, redisTemplate);
		UserAccountServiceImpl service = new UserAccountServiceImpl(accountRepository, Clock.fixed(NOW, ZoneOffset.UTC),
				revocationStore, lookup);

		UUID id = UUID.randomUUID();
		Account account = Account.createNormalUser("u@example.test", "user1", "User", "hash", NOW.minusSeconds(60));
		when(accountRepository.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(account));

		service.updatePasswordHash(id, "reset-hash", true, true);
		assertThat(account.getTokenValidAfter()).isEqualTo(NOW);
		verify(revocationStore).revokeAccountTokens(id, NOW);
		verify(redisTemplate).delete("mediq:auth_state:" + id);

		service.suspendAccount(id, NOW.plus(Duration.ofDays(7)), "Policy violation");
		assertThat(account.getStatus()).isEqualTo(AccountStatus.SUSPENDED);
		assertThat(account.getTokenValidAfter()).isEqualTo(NOW);
		verify(revocationStore, times(2)).revokeAccountTokens(id, NOW);
		verify(redisTemplate, times(2)).delete("mediq:auth_state:" + id);
	}

	@Test
	@SuppressWarnings("unchecked")
	void accountRevocationLookupUsesShortLivedRedisCacheAfterFirstDbRead() {
		StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
		ValueOperations<String, String> valueOps = mock(ValueOperations.class);
		when(redisTemplate.opsForValue()).thenReturn(valueOps);

		UUID id = UUID.randomUUID();
		Account active = Account.createNormalUser("u@example.test", "user1", "User", "hash", NOW.minusSeconds(60));
		ReflectionTestUtils.setField(active, "tokenValidAfter", NOW);
		when(valueOps.get("mediq:auth_state:" + id)).thenReturn(null, "1|" + NOW.toEpochMilli());
		when(accountRepository.findById(id)).thenReturn(Optional.of(active));

		AccountRevocationLookupImpl lookup = new AccountRevocationLookupImpl(accountRepository, redisTemplate);
		Optional<AccountRevocationLookup.AccountAuthState> first = lookup.findAuthState(id);
		Optional<AccountRevocationLookup.AccountAuthState> second = lookup.findAuthState(id);

		assertThat(first).contains(new AccountRevocationLookup.AccountAuthState(true, NOW));
		assertThat(second).contains(new AccountRevocationLookup.AccountAuthState(true, NOW));
		verify(accountRepository, times(1)).findById(id);
		verify(valueOps).set("mediq:auth_state:" + id, "1|" + NOW.toEpochMilli(), Duration.ofSeconds(30));
	}

}
