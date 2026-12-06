package com.mediq.auth.internal;

import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.UUID;

import com.mediq.auth.EmailVerificationTokenRepository;
import com.mediq.auth.PasskeyRepository;
import com.mediq.auth.PasswordResetTokenRepository;
import com.mediq.auth.RefreshTokenRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AuthAccountDeletionParticipantTest {

	@Mock
	private RefreshTokenRepository refreshTokenRepository;

	@Mock
	private PasskeyRepository passkeyRepository;

	@Mock
	private EmailVerificationTokenRepository emailVerificationTokenRepository;

	@Mock
	private PasswordResetTokenRepository passwordResetTokenRepository;

	@InjectMocks
	private AuthAccountDeletionParticipant participant;

	@Test
	void revokesSessionsAndRemovesPasskeysAndPendingTokens() {
		UUID accountId = UUID.randomUUID();
		Instant now = Instant.parse("2026-12-05T08:00:00Z");

		participant.onAccountDeleting(accountId, now);

		verify(refreshTokenRepository).revokeAllActiveByAccountId(accountId, now);
		verify(passkeyRepository).deleteAllByAccountId(accountId);
		verify(emailVerificationTokenRepository).deleteUnusedByAccountId(accountId);
		verify(passwordResetTokenRepository).deleteUnusedByAccountId(accountId);
	}

}
