package com.mediq.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.mail.EmailTemplateRenderer;
import com.mediq.common.mail.MailAdapter;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.common.storage.StorageException;
import com.mediq.security.PasswordConfirmationLimiter;
import com.mediq.security.Role;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.entity.Account;
import com.mediq.user.internal.AccountDeletionServiceImpl;
import com.mediq.user.internal.AccountRevocationLookupImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class AccountDeletionServiceImplTest {

	private static final Instant NOW = Instant.parse("2026-12-05T08:00:00Z");
	private static final String PASSWORD = "MediQ!Example2026";

	@Mock
	private AccountRepository accountRepository;

	@Mock
	private AccountDeletionParticipant participant;

	@Mock
	private TokenRevocationStore tokenRevocationStore;

	@Mock
	private AccountRevocationLookupImpl revocationLookup;

	@Mock
	private StorageAdapter storage;

	@Mock
	private MailAdapter mailAdapter;

	@Mock
	private PasswordConfirmationLimiter passwordConfirmationLimiter;

	private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
	private final EmailTemplateRenderer renderer = new EmailTemplateRenderer();

	private AccountDeletionServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new AccountDeletionServiceImpl(accountRepository, passwordEncoder,
				TransactionOperations.withoutTransaction(), List.of(participant), tokenRevocationStore,
				revocationLookup, storage, mailAdapter, renderer, passwordConfirmationLimiter,
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	private Account member(Role role) {
		Account account = Account.createNormalUser("duy@example.test", "nguyen_duy", "Nguyễn Duy",
				passwordEncoder.encode(PASSWORD), NOW.minusSeconds(86_400));
		ReflectionTestUtils.setField(account, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(account, "role", role);
		return account;
	}

	private void found(Account account) {
		when(accountRepository.findByIdAndDeletedAtIsNull(account.getId())).thenReturn(Optional.of(account));
	}

	@Test
	void deletionScrubsEveryPersonalFieldAndKeepsTheRow() {
		Account account = member(Role.VERIFIED_DOCTOR);
		account.changeBio("Bác sĩ nội khoa");
		account.enableTwoFactor("encrypted-secret", NOW.minusSeconds(60));
		found(account);

		service.deleteOwnAccount(account.getId(), PASSWORD);

		assertThat(account.getStatus()).isEqualTo(AccountStatus.DELETED);
		assertThat(account.getDeletedAt()).isEqualTo(NOW);
		assertThat(account.getEmail()).isNull();
		assertThat(account.getPasswordHash()).isNull();
		assertThat(account.getTotpSecret()).isNull();
		assertThat(account.isTwoFactorEnabled()).isFalse();
		assertThat(account.getBio()).isNull();
		assertThat(account.getAvatarKey()).isNull();
		assertThat(account.getDisplayName()).isEqualTo("Deleted MediQ user");
		assertThat(account.getUsername()).isEqualTo("deleted_user");
		assertThat(account.getTokenValidAfter()).isEqualTo(NOW);
		verify(accountRepository).saveAndFlush(account);
	}

	@Test
	void everyParticipantRunsInsideTheTransactionAndTokensAreRevokedAfterwards() {
		Account account = member(Role.NORMAL_USER);
		found(account);

		service.deleteOwnAccount(account.getId(), PASSWORD);

		InOrder order = inOrder(accountRepository, participant, tokenRevocationStore, revocationLookup);
		order.verify(accountRepository).saveAndFlush(account);
		order.verify(participant).onAccountDeleting(account.getId(), NOW);
		order.verify(tokenRevocationStore).revokeAccountTokens(account.getId(), NOW);
		order.verify(revocationLookup).evict(account.getId());
	}

	@Test
	void confirmationEmailGoesToTheOldAddressAndTheAvatarIsPurged() {
		Account account = member(Role.NORMAL_USER);
		String prefix = "avatars/" + UUID.randomUUID() + "/";
		account.replaceAvatarKey(prefix);
		found(account);

		service.deleteOwnAccount(account.getId(), PASSWORD);

		verify(mailAdapter).send(org.mockito.ArgumentMatchers.eq("duy@example.test"),
				org.mockito.ArgumentMatchers.contains("đã được xoá"),
				org.mockito.ArgumentMatchers.contains("Nguyễn Duy"), org.mockito.ArgumentMatchers.contains("Nguyễn Duy"));
		verify(storage).deletePublicPrefix(prefix);
	}

	@Test
	void wrongPasswordIs403AndNothingChanges() {
		Account account = member(Role.NORMAL_USER);
		found(account);

		assertThatThrownBy(() -> service.deleteOwnAccount(account.getId(), "not-the-password"))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(UserErrorCode.INVALID_PASSWORD));

		assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
		verify(passwordConfirmationLimiter).registerAttempt(account.getId());
		verify(passwordConfirmationLimiter, never()).reset(any());
		verify(accountRepository, never()).saveAndFlush(any());
		verifyNoInteractions(participant, tokenRevocationStore, mailAdapter, storage);
	}

	@Test
	void aBlockedAccountGets429WithoutAnyPasswordCheckOrChange() {
		Account account = member(Role.NORMAL_USER);
		found(account);
		when(passwordConfirmationLimiter.registerAttempt(account.getId())).thenReturn(OptionalLong.of(300L));

		assertThatThrownBy(() -> service.deleteOwnAccount(account.getId(), PASSWORD))
			.isInstanceOfSatisfying(AppException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.TOO_MANY_REQUESTS);
				assertThat(ex.getDetails()).containsEntry("retryAfterSeconds", 300L);
			});

		assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
		verify(passwordConfirmationLimiter, never()).reset(any());
		verify(accountRepository, never()).saveAndFlush(any());
		verifyNoInteractions(participant, tokenRevocationStore, mailAdapter, storage);
	}

	@Test
	void theRightPasswordClearsEarlierFailures() {
		Account account = member(Role.NORMAL_USER);
		found(account);
		service.deleteOwnAccount(account.getId(), PASSWORD);

		verify(passwordConfirmationLimiter).reset(account.getId());
	}

	@Test
	void adminCannotDeleteThemselves() {
		Account admin = member(Role.ADMIN);
		found(admin);

		assertThatThrownBy(() -> service.deleteOwnAccount(admin.getId(), PASSWORD))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));

		verifyNoInteractions(participant, mailAdapter);
	}

	@Test
	void suspendedAccountCannotDeleteItself() {
		Account account = member(Role.NORMAL_USER);
		account.suspend(null, "violation", NOW.minusSeconds(10));
		found(account);

		assertThatThrownBy(() -> service.deleteOwnAccount(account.getId(), PASSWORD))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.TOKEN_REVOKED));

		verifyNoInteractions(participant, mailAdapter);
	}

	@Test
	void aFailingParticipantAbortsBeforeAnyPostCommitStep() {
		Account account = member(Role.NORMAL_USER);
		found(account);
		doThrow(new IllegalStateException("boom")).when(participant).onAccountDeleting(any(), any());

		assertThatThrownBy(() -> service.deleteOwnAccount(account.getId(), PASSWORD))
			.isInstanceOf(IllegalStateException.class);

		verifyNoInteractions(tokenRevocationStore, mailAdapter, storage);
	}

	@Test
	void failedEmailOrPurgeNeverUndoesTheDeletion() {
		Account account = member(Role.NORMAL_USER);
		account.replaceAvatarKey("avatars/" + UUID.randomUUID() + "/");
		found(account);
		doThrow(new IllegalStateException("smtp down")).when(mailAdapter).send(anyString(), anyString(), anyString(),
				anyString());
		doThrow(new StorageException("minio down", null)).when(storage).deletePublicPrefix(anyString());
		doThrow(new IllegalStateException("redis down")).when(tokenRevocationStore).revokeAccountTokens(any(), any());

		service.deleteOwnAccount(account.getId(), PASSWORD);

		assertThat(account.getStatus()).isEqualTo(AccountStatus.DELETED);
	}

}
