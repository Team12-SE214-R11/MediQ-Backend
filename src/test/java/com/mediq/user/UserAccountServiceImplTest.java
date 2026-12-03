package com.mediq.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.user.internal.AccountRevocationLookupImpl;
import com.mediq.user.internal.UserAccountServiceImpl;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;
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

}
