package com.mediq.user.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.mail.EmailTemplateRenderer;
import com.mediq.common.mail.EmailTemplateRenderer.RenderedEmail;
import com.mediq.common.mail.MailAdapter;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.security.PasswordConfirmationLimiter;
import com.mediq.security.Role;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.Account;
import com.mediq.user.AccountDeletionParticipant;
import com.mediq.user.AccountDeletionService;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class AccountDeletionServiceImpl implements AccountDeletionService {

	private static final Logger log = LoggerFactory.getLogger(AccountDeletionServiceImpl.class);

	private final AccountRepository accountRepository;
	private final PasswordEncoder passwordEncoder;
	private final TransactionOperations transactions;
	private final List<AccountDeletionParticipant> participants;
	private final TokenRevocationStore tokenRevocationStore;
	private final AccountRevocationLookupImpl revocationLookup;
	private final StorageAdapter storage;
	private final MailAdapter mailAdapter;
	private final EmailTemplateRenderer emailTemplateRenderer;
	private final PasswordConfirmationLimiter passwordConfirmationLimiter;
	private final Clock clock;

	public AccountDeletionServiceImpl(AccountRepository accountRepository, PasswordEncoder passwordEncoder,
			TransactionOperations transactions, List<AccountDeletionParticipant> participants,
			TokenRevocationStore tokenRevocationStore, AccountRevocationLookupImpl revocationLookup,
			StorageAdapter storage, MailAdapter mailAdapter, EmailTemplateRenderer emailTemplateRenderer,
			PasswordConfirmationLimiter passwordConfirmationLimiter, Clock clock) {
		this.accountRepository = accountRepository;
		this.passwordEncoder = passwordEncoder;
		this.transactions = transactions;
		this.participants = participants;
		this.tokenRevocationStore = tokenRevocationStore;
		this.revocationLookup = revocationLookup;
		this.storage = storage;
		this.mailAdapter = mailAdapter;
		this.emailTemplateRenderer = emailTemplateRenderer;
		this.passwordConfirmationLimiter = passwordConfirmationLimiter;
		this.clock = clock;
	}

	/** Deliberately not {@code @Transactional}: the password hash check, storage and SMTP stay outside the transaction. */
	@Override
	public void deleteOwnAccount(UUID accountId, String password) {
		Account account = requireDeletable(accountId);
		OptionalLong blockedFor = passwordConfirmationLimiter.retryAfterSeconds(accountId);
		if (blockedFor.isPresent()) {
			throw AppException.withDetails(CommonErrorCode.TOO_MANY_REQUESTS,
					Map.of("retryAfterSeconds", blockedFor.getAsLong()));
		}
		if (!passwordEncoder.matches(password, account.getPasswordHash())) {
			passwordConfirmationLimiter.recordFailure(accountId);
			throw new AppException(UserErrorCode.INVALID_PASSWORD, "Mật khẩu xác nhận không đúng. Vui lòng nhập lại.");
		}
		passwordConfirmationLimiter.reset(accountId);

		Instant now = clock.instant();
		Deleted deleted = transactions.execute(status -> {
			Account current = requireDeletable(accountId);
			Deleted snapshot = new Deleted(current.getEmail(), current.getDisplayName(), current.getAvatarKey());
			current.markDeleted(now);
			accountRepository.saveAndFlush(current);
			for (AccountDeletionParticipant participant : participants) {
				participant.onAccountDeleting(accountId, now);
			}
			return snapshot;
		});

		// The transaction committed: from here on nothing may undo the deletion.
		revokeAccessTokens(accountId, now);
		if (deleted.avatarKey() != null) {
			purgeAvatar(deleted.avatarKey());
		}
		sendConfirmation(deleted.email(), deleted.displayName());
	}

	/** SUSPENDED accounts cannot delete themselves (UC-USR-004 E2); ADMIN never can (E3). */
	private Account requireDeletable(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.orElseThrow(() -> new AppException(CommonErrorCode.TOKEN_REVOKED));
		if (account.getRole() == Role.ADMIN) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED, "Tài khoản quản trị không thể tự xoá.");
		}
		if (account.getStatus() != AccountStatus.ACTIVE) {
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}
		return account;
	}

	private void revokeAccessTokens(UUID accountId, Instant now) {
		try {
			tokenRevocationStore.revokeAccountTokens(accountId, now);
			revocationLookup.evict(accountId);
		}
		catch (RuntimeException ex) {
			// The account is DELETED, so the auth-state lookup rejects its tokens anyway once the cache expires.
			log.warn("Could not revoke tokens in Redis for deleted account {}", accountId, ex);
		}
	}

	private void purgeAvatar(String prefix) {
		try {
			storage.deletePublicPrefix(prefix);
		}
		catch (RuntimeException ex) {
			log.warn("Could not delete avatar objects under {}", prefix, ex);
		}
	}

	/** EM-03 goes straight to SMTP: the old address is kept in memory only and never queued for retry (E7). */
	private void sendConfirmation(String email, String displayName) {
		try {
			RenderedEmail message = emailTemplateRenderer.renderAccountDeleted(displayName);
			mailAdapter.send(email, message.subject(), message.htmlBody(), message.textBody());
		}
		catch (RuntimeException ex) {
			log.warn("Could not send the account deletion email", ex);
		}
	}

	private record Deleted(String email, String displayName, String avatarKey) {
	}

}
