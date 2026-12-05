package com.mediq.auth.internal;

import java.time.Instant;
import java.util.UUID;

import com.mediq.auth.EmailVerificationTokenRepository;
import com.mediq.auth.PasskeyRepository;
import com.mediq.auth.PasswordResetTokenRepository;
import com.mediq.auth.RefreshTokenRepository;
import com.mediq.user.AccountDeletionParticipant;

import org.springframework.stereotype.Component;

/**
 * Removes the sign-in data owned by {@code auth} when an account is deleted (BR-25a, BR-25c): every Refresh Token is
 * revoked, every Passkey and every unused verification or reset token is deleted. Runs inside the deletion transaction.
 */
@Component
class AuthAccountDeletionParticipant implements AccountDeletionParticipant {

	private final RefreshTokenRepository refreshTokenRepository;
	private final PasskeyRepository passkeyRepository;
	private final EmailVerificationTokenRepository emailVerificationTokenRepository;
	private final PasswordResetTokenRepository passwordResetTokenRepository;

	AuthAccountDeletionParticipant(RefreshTokenRepository refreshTokenRepository, PasskeyRepository passkeyRepository,
			EmailVerificationTokenRepository emailVerificationTokenRepository,
			PasswordResetTokenRepository passwordResetTokenRepository) {
		this.refreshTokenRepository = refreshTokenRepository;
		this.passkeyRepository = passkeyRepository;
		this.emailVerificationTokenRepository = emailVerificationTokenRepository;
		this.passwordResetTokenRepository = passwordResetTokenRepository;
	}

	@Override
	public void onAccountDeleting(UUID accountId, Instant now) {
		refreshTokenRepository.revokeAllActiveByAccountId(accountId, now);
		passkeyRepository.deleteAllByAccountId(accountId);
		emailVerificationTokenRepository.deleteUnusedByAccountId(accountId);
		passwordResetTokenRepository.deleteUnusedByAccountId(accountId);
	}

}
