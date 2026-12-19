package com.mediq.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

import com.mediq.auth.AuthErrorCode;
import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.LoginOutcome;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.EmailVerificationTokenRepository;
import com.mediq.auth.PasswordResetTokenRepository;
import com.mediq.auth.ResendVerificationRateLimiter;
import com.mediq.auth.TwoFactorStateStore;
import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.ResetPasswordRequest;
import com.mediq.auth.dto.SessionResponse;
import com.mediq.auth.dto.TwoFactorAction;
import com.mediq.auth.dto.TwoFactorRequest;
import com.mediq.auth.dto.TwoFactorResponse;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.auth.dto.VerifyTwoFactorRequest;
import com.mediq.auth.entity.EmailVerificationToken;
import com.mediq.auth.entity.PasswordResetToken;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.MessageResponse;
import com.mediq.common.mail.EmailOutboxService;
import com.mediq.security.PasswordConfirmationLimiter;
import com.mediq.security.Role;
import com.mediq.user.AccountConflictException;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.user.UserAccountService.AccountCredentialView;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-03T06:00:00Z");

	@Mock
	private UserAccountService userAccountService;

	@Mock
	private EmailVerificationTokenRepository verificationTokenRepository;

	@Mock
	private PasswordResetTokenRepository passwordResetTokenRepository;

	@Mock
	private RefreshSessionService refreshSessionService;

	@Mock
	private EmailOutboxService emailOutboxService;

	@Mock
	private ResendVerificationRateLimiter resendRateLimiter;

	@Mock
	private PasswordConfirmationLimiter passwordConfirmationLimiter;

	@Mock
	private TotpService totpService;

	@Mock
	private TotpSecretCipher totpSecretCipher;

	@Mock
	private TwoFactorStateStore twoFactorStateStore;

	@Mock
	private PasskeyService passkeyService;

	@Mock
	private PasswordEncoder passwordEncoder;

	private AuthServiceImpl authService;

	@BeforeEach
	void setUp() {
		when(passwordEncoder.encode(anyString())).thenReturn("dummy-hash");
		authService = new AuthServiceImpl(userAccountService, verificationTokenRepository, passwordResetTokenRepository,
				refreshSessionService, emailOutboxService, resendRateLimiter, totpService, totpSecretCipher,
				twoFactorStateStore, passkeyService, passwordEncoder, passwordConfirmationLimiter,
				Clock.fixed(NOW, ZoneOffset.UTC));
		clearInvocations(passwordEncoder); // Only count password operations performed during the request.
	}

	@Test
	void registerNormalizesEmailAndUsernameHashesPasswordStores24hTokenHashAndEnqueuesOutbox() {
		UUID accountId = UUID.randomUUID();
		when(userAccountService.existsActiveByEmail("duy@example.test")).thenReturn(false);
		when(userAccountService.existsActiveByUsername("duy_nguyen")).thenReturn(false);
		when(passwordEncoder.encode("MediQ2026!")).thenReturn("encoded-bcrypt-hash");
		when(userAccountService.registerNormalUser("duy@example.test", "duy_nguyen", "Nguyễn Duy",
				"encoded-bcrypt-hash"))
			.thenReturn(new AccountAuthView(accountId, "duy@example.test", "duy_nguyen", "Nguyễn Duy",
					Role.NORMAL_USER, AccountStatus.ACTIVE, false, null, null));

		RegisterResponse response = authService
			.register(new RegisterRequest("Duy@Example.TEST", "Duy_Nguyen", "Nguyễn Duy", "MediQ2026!"));

		assertThat(response.id()).isEqualTo(accountId);
		assertThat(response.role()).isEqualTo(Role.NORMAL_USER);
		assertThat(response.status()).isEqualTo(AccountStatus.ACTIVE);
		assertThat(response.emailVerified()).isFalse();
		assertThat(response.message()).isEqualTo(AuthMapper.REGISTER_SUCCESS_MESSAGE);

		ArgumentCaptor<String> rawTokenCaptor = ArgumentCaptor.forClass(String.class);
		verify(emailOutboxService).enqueueVerificationEmail(eq(accountId), eq("duy@example.test"), eq("Nguyễn Duy"),
				rawTokenCaptor.capture(), eq(NOW.plus(Duration.ofHours(24))));
		String rawToken = rawTokenCaptor.getValue();
		assertThat(rawToken).hasSize(43);

		ArgumentCaptor<EmailVerificationToken> tokenCaptor = ArgumentCaptor.forClass(EmailVerificationToken.class);
		verify(verificationTokenRepository).save(tokenCaptor.capture());
		EmailVerificationToken stored = tokenCaptor.getValue();
		assertThat(stored.getTokenHash()).isEqualTo(TokenHashUtils.sha256Hex(rawToken));
		assertThat(stored.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
	}

	@Test
	void registerRejectsDuplicateEmailAndUsernameIncludingConcurrentConflict() {
		when(userAccountService.existsActiveByEmail("duy@example.test")).thenReturn(true);
		assertThatThrownBy(() -> authService
			.register(new RegisterRequest("Duy@Example.TEST", "duy_nguyen", "Nguyễn Duy", "MediQ2026!")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.EMAIL_ALREADY_EXISTS);

		when(userAccountService.existsActiveByEmail("duy@example.test")).thenReturn(false);
		when(userAccountService.existsActiveByUsername("duy_nguyen")).thenReturn(true);
		assertThatThrownBy(() -> authService
			.register(new RegisterRequest("duy@example.test", "Duy_Nguyen", "Nguyễn Duy", "MediQ2026!")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.USERNAME_ALREADY_EXISTS);

		when(userAccountService.existsActiveByUsername("duy_nguyen")).thenReturn(false);
		when(passwordEncoder.encode("MediQ2026!")).thenReturn("hash");
		when(userAccountService.registerNormalUser(anyString(), anyString(), anyString(), anyString()))
			.thenThrow(new AccountConflictException(AccountConflictException.ConflictField.USERNAME));
		assertThatThrownBy(() -> authService
			.register(new RegisterRequest("duy@example.test", "duy_nguyen", "Nguyễn Duy", "MediQ2026!")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.USERNAME_ALREADY_EXISTS);

		verifyNoInteractions(emailOutboxService, verificationTokenRepository);
	}

	@Test
	void verifyEmailMarksAccountVerifiedAndConsumesTokenAtomically() {
		UUID accountId = UUID.randomUUID();
		UUID tokenId = UUID.randomUUID();
		String rawToken = "valid-32-byte-token-value";
		EmailVerificationToken stored = EmailVerificationToken.issue(accountId, TokenHashUtils.sha256Hex(rawToken),
				NOW.minus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(23)));
		ReflectionTestUtils.setField(stored, "id", tokenId);

		when(verificationTokenRepository.findByTokenHash(TokenHashUtils.sha256Hex(rawToken)))
			.thenReturn(Optional.of(stored));
		when(userAccountService.findActiveOrSuspendedById(accountId))
			.thenReturn(Optional.of(new AccountAuthView(accountId, "duy@example.test", "duy_nguyen", "Nguyễn Duy",
					Role.NORMAL_USER, AccountStatus.ACTIVE, false, null, null)));
		when(verificationTokenRepository.markUsedIfUnused(tokenId, NOW)).thenReturn(1);

		MessageResponse response = authService.verifyEmail(new VerifyEmailRequest(rawToken));

		assertThat(response.message()).isEqualTo(AuthMapper.VERIFY_SUCCESS_MESSAGE);
		verify(userAccountService).markEmailVerified(accountId);
	}

	@Test
	void verifyEmailRejectsInvalidExpiredAlreadyVerifiedAndSuspendedStates() {
		when(verificationTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> authService.verifyEmail(new VerifyEmailRequest("missing")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.VERIFICATION_TOKEN_INVALID);

		UUID accountId = UUID.randomUUID();
		EmailVerificationToken expired = EmailVerificationToken.issue(accountId, TokenHashUtils.sha256Hex("expired"),
				NOW.minus(Duration.ofHours(25)), NOW);
		when(verificationTokenRepository.findByTokenHash(TokenHashUtils.sha256Hex("expired")))
			.thenReturn(Optional.of(expired));
		when(userAccountService.findActiveOrSuspendedById(accountId))
			.thenReturn(Optional.of(new AccountAuthView(accountId, "duy@example.test", "duy", "Duy",
					Role.NORMAL_USER, AccountStatus.ACTIVE, false, null, null)));
		assertThatThrownBy(() -> authService.verifyEmail(new VerifyEmailRequest("expired")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.VERIFICATION_TOKEN_EXPIRED);

		when(userAccountService.findActiveOrSuspendedById(accountId))
			.thenReturn(Optional.of(new AccountAuthView(accountId, "duy@example.test", "duy", "Duy",
					Role.NORMAL_USER, AccountStatus.ACTIVE, true, null, null)));
		assertThatThrownBy(() -> authService.verifyEmail(new VerifyEmailRequest("expired")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.EMAIL_ALREADY_VERIFIED);

		when(userAccountService.findActiveOrSuspendedById(accountId))
			.thenReturn(Optional.of(new AccountAuthView(accountId, "duy@example.test", "duy", "Duy",
					Role.NORMAL_USER, AccountStatus.SUSPENDED, false, null, NOW)));
		assertThatThrownBy(() -> authService.verifyEmail(new VerifyEmailRequest("expired")))
			.isInstanceOf(AppException.class)
			.satisfies(ex -> {
				AppException appEx = (AppException) ex;
				assertThat(appEx.getErrorCode()).isEqualTo(AuthErrorCode.ACCOUNT_SUSPENDED);
				assertThat(appEx.getDetails()).containsKey("suspendedUntil");
				assertThat(appEx.getDetails().get("suspendedUntil")).isNull();
			});

		verify(userAccountService, never()).markEmailVerified(any());
	}

	@Test
	void resendVerificationCountsUnknownVerifiedAndSuspendedEmailsWithoutIssuingTokens() {
		when(userAccountService.findActiveOrSuspendedByEmail("unknown@example.test")).thenReturn(Optional.empty());
		MessageResponse unknownResp = authService
			.resendVerification(new ResendVerificationRequest("Unknown@Example.TEST"));
		assertThat(unknownResp.message()).isEqualTo(AuthMapper.RESEND_ACCEPTED_MESSAGE);
		verify(resendRateLimiter).checkAndRecord("unknown@example.test");

		UUID accountId = UUID.randomUUID();
		when(userAccountService.findActiveOrSuspendedByEmail("verified@example.test"))
			.thenReturn(Optional.of(new AccountAuthView(accountId, "verified@example.test", "u1", "U1",
					Role.NORMAL_USER, AccountStatus.ACTIVE, true, null, null)));
		assertThat(authService.resendVerification(new ResendVerificationRequest("verified@example.test")).message())
			.isEqualTo(AuthMapper.RESEND_ACCEPTED_MESSAGE);

		when(userAccountService.findActiveOrSuspendedByEmail("suspended@example.test"))
			.thenReturn(Optional.of(new AccountAuthView(accountId, "suspended@example.test", "u3", "U3",
					Role.NORMAL_USER, AccountStatus.SUSPENDED, false, null, null)));
		assertThat(authService.resendVerification(new ResendVerificationRequest("suspended@example.test")).message())
			.isEqualTo(AuthMapper.RESEND_ACCEPTED_MESSAGE);
		verify(resendRateLimiter).checkAndRecord("verified@example.test");
		verify(resendRateLimiter).checkAndRecord("suspended@example.test");
		verifyNoInteractions(verificationTokenRepository, emailOutboxService);
	}

	@Test
	void resendVerificationRejectsThrottledRequestsBeforeAccountLookup() {
		when(resendRateLimiter.checkAndRecord("limited@example.test")).thenReturn(OptionalLong.of(42L));
		assertThatThrownBy(() -> authService.resendVerification(new ResendVerificationRequest("Limited@Example.TEST")))
			.isInstanceOf(AppException.class)
			.satisfies(ex -> {
				AppException appEx = (AppException) ex;
				assertThat(appEx.getErrorCode()).isEqualTo(CommonErrorCode.TOO_MANY_REQUESTS);
				assertThat(appEx.getDetails()).containsEntry("retryAfterSeconds", 42L);
			});

		verifyNoInteractions(userAccountService, verificationTokenRepository, emailOutboxService);
	}

	@Test
	void resendVerificationReplacesUnusedTokensOnlyForAnEligibleAccount() {
		UUID accountId = UUID.randomUUID();
		when(userAccountService.findActiveOrSuspendedByEmail("pending@example.test"))
			.thenReturn(Optional.of(new AccountAuthView(accountId, "pending@example.test", "u2", "U2",
					Role.NORMAL_USER, AccountStatus.ACTIVE, false, null, null)));
		MessageResponse okResp = authService.resendVerification(new ResendVerificationRequest("pending@example.test"));
		assertThat(okResp.message()).isEqualTo(AuthMapper.RESEND_ACCEPTED_MESSAGE);
		verify(resendRateLimiter).checkAndRecord("pending@example.test");
		verify(verificationTokenRepository).deleteUnusedByAccountId(accountId);
		verify(verificationTokenRepository).save(any(EmailVerificationToken.class));
		verify(emailOutboxService).enqueueVerificationEmail(eq(accountId), eq("pending@example.test"), eq("U2"),
				anyString(), eq(NOW.plus(Duration.ofHours(24))));
	}

	@Test
	void loginWithoutCredentialsChecksThePrecomputedHashOnceAndRejectsEvenAMatch() {
		when(userAccountService.findCredentialsByEmail("missing@example.test")).thenReturn(Optional.empty());
		when(passwordEncoder.matches("MediQ2026!", "dummy-hash")).thenReturn(true);

		assertThatThrownBy(() -> authService.login(new LoginRequest("Missing@Example.TEST", "MediQ2026!"),
				ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.INVALID_CREDENTIALS);

		verify(passwordEncoder).matches("MediQ2026!", "dummy-hash");
		verifyNoMoreInteractions(passwordEncoder);
		verify(userAccountService, never()).recordFailedLoginAttempt(any());
		verifyNoInteractions(refreshSessionService, twoFactorStateStore);
	}

	@Test
	void loginEnforcesLockoutBeforePasswordChecksRecordsFailureAndChecksStatusOnlyAfterMatch() {
		UUID accountId = UUID.randomUUID();

		Instant lockExpires = NOW.plusSeconds(600);
		AccountCredentialView lockedAccount = new AccountCredentialView(accountId, "locked@example.test", "locked1",
				"Locked", Role.NORMAL_USER, AccountStatus.ACTIVE, true, false, null, "hash", (short) 5, lockExpires,
				null, null);
		when(userAccountService.findCredentialsByEmail("locked@example.test")).thenReturn(Optional.of(lockedAccount));
		assertThatThrownBy(() -> authService.login(new LoginRequest("locked@example.test", "MediQ2026!"),
				ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.satisfies(ex -> {
				AppException appEx = (AppException) ex;
				assertThat(appEx.getErrorCode()).isEqualTo(AuthErrorCode.ACCOUNT_LOCKED);
				assertThat(appEx.getDetails()).containsEntry("lockExpiresAt", lockExpires);
			});
		verifyNoInteractions(passwordEncoder);

		// Unverified + wrong password must still return INVALID_CREDENTIALS (not EMAIL_NOT_VERIFIED) and record attempt.
		AccountCredentialView unverified = new AccountCredentialView(accountId, "unverified@example.test", "u1",
				"User", Role.NORMAL_USER, AccountStatus.ACTIVE, false, false, null, "hash", (short) 0, null, null,
				null);
		when(userAccountService.findCredentialsByEmail("unverified@example.test")).thenReturn(Optional.of(unverified));
		when(passwordEncoder.matches("WrongPass!", "hash")).thenReturn(false);
		assertThatThrownBy(() -> authService.login(new LoginRequest("unverified@example.test", "WrongPass!"),
				ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.INVALID_CREDENTIALS);
		verify(passwordEncoder).matches("WrongPass!", "hash");
		verifyNoMoreInteractions(passwordEncoder);
		verify(userAccountService).recordFailedLoginAttempt(accountId);

		when(passwordEncoder.matches("MediQ2026!", "hash")).thenReturn(true);
		assertThatThrownBy(() -> authService.login(new LoginRequest("unverified@example.test", "MediQ2026!"),
				ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.EMAIL_NOT_VERIFIED);

		AccountCredentialView suspended = new AccountCredentialView(accountId, "suspended@example.test", "u2", "User",
				Role.NORMAL_USER, AccountStatus.SUSPENDED, true, false, null, "hash", (short) 0, null,
				NOW.plusSeconds(3600), null);
		when(userAccountService.findCredentialsByEmail("suspended@example.test")).thenReturn(Optional.of(suspended));
		assertThatThrownBy(() -> authService.login(new LoginRequest("suspended@example.test", "MediQ2026!"),
				ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.satisfies(ex -> {
				AppException appEx = (AppException) ex;
				assertThat(appEx.getErrorCode()).isEqualTo(AuthErrorCode.ACCOUNT_SUSPENDED);
				assertThat(appEx.getDetails()).containsEntry("suspendedUntil", NOW.plusSeconds(3600));
			});
	}

	@Test
	void loginSuccessAndRefreshAndLogoutDelegateToRefreshSessionService() {
		UUID accountId = UUID.randomUUID();
		AccountCredentialView active = new AccountCredentialView(accountId, "duy@example.test", "duy1", "Duy",
				Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE, true, false, null, "hash", (short) 2, null, null, null);
		when(userAccountService.findCredentialsByEmail("duy@example.test")).thenReturn(Optional.of(active));
		when(passwordEncoder.matches("MediQ2026!", "hash")).thenReturn(true);
		SessionTokenPair expectedSession = new SessionTokenPair(
				new SessionResponse("access-jwt", "Bearer", 900L, Role.VERIFIED_DOCTOR), "refresh-jwt");
		ClientMetadata metadata = new ClientMetadata("127.0.0.1", "TestBrowser");
		when(refreshSessionService.issueNewSession(active, metadata)).thenReturn(expectedSession);
		when(refreshSessionService.rotateSession("refresh-jwt", metadata)).thenReturn(expectedSession);

		assertThat(authService.login(new LoginRequest("Duy@Example.TEST", "MediQ2026!"), metadata))
			.isEqualTo(new LoginOutcome.Authenticated(expectedSession));
		assertThat(authService.refresh("refresh-jwt", metadata)).isEqualTo(expectedSession);

		authService.logout(accountId, "refresh-jwt");
		verify(refreshSessionService).logoutSession(accountId, "refresh-jwt");
	}

	@Test
	void forgotPasswordSuppressesIneligibleAccountsAndIssues10MinuteTokenForVerifiedActiveUser() {
		when(userAccountService.findCredentialsByEmail("missing@example.test")).thenReturn(Optional.empty());
		assertThat(authService.forgotPassword(new ForgotPasswordRequest("Missing@Example.TEST")).message())
			.isEqualTo(AuthMapper.FORGOT_PASSWORD_ACCEPTED_MESSAGE);
		verifyNoInteractions(passwordResetTokenRepository, emailOutboxService);

		UUID accountId = UUID.randomUUID();
		AccountCredentialView suspended = new AccountCredentialView(accountId, "sus@example.test", "sus1", "Suspended",
				Role.NORMAL_USER, AccountStatus.SUSPENDED, true, false, null, "hash", (short) 0, null,
				NOW.plusSeconds(60), null);
		when(userAccountService.findCredentialsByEmail("sus@example.test")).thenReturn(Optional.of(suspended));
		assertThat(authService.forgotPassword(new ForgotPasswordRequest("sus@example.test")).message())
			.isEqualTo(AuthMapper.FORGOT_PASSWORD_ACCEPTED_MESSAGE);
		verifyNoInteractions(passwordResetTokenRepository, emailOutboxService);

		AccountCredentialView active = new AccountCredentialView(accountId, "duy@example.test", "duy1", "Duy",
				Role.NORMAL_USER, AccountStatus.ACTIVE, true, false, null, "hash", (short) 0, null, null, null);
		when(userAccountService.findCredentialsByEmail("duy@example.test")).thenReturn(Optional.of(active));
		MessageResponse accepted = authService.forgotPassword(new ForgotPasswordRequest("Duy@Example.TEST"));
		assertThat(accepted.message()).isEqualTo(AuthMapper.FORGOT_PASSWORD_ACCEPTED_MESSAGE);

		verify(passwordResetTokenRepository).deleteUnusedByAccountId(accountId);
		verify(passwordResetTokenRepository).save(any(PasswordResetToken.class));
		verify(emailOutboxService).enqueuePasswordResetEmail(eq(accountId), eq("duy@example.test"), eq("Duy"),
				anyString(), eq(NOW.plus(Duration.ofMinutes(10))));
	}

	@Test
	void resetPasswordValidatesTokenExpiryAndStateThenUpdatesHashClearsLockoutAndRevokesSessions() {
		UUID accountId = UUID.randomUUID();
		UUID tokenId = UUID.randomUUID();
		String rawToken = "reset-token-raw";
		String tokenHash = TokenHashUtils.sha256Hex(rawToken);

		PasswordResetToken expired = PasswordResetToken.issue(accountId, tokenHash, NOW.minusSeconds(700),
				NOW.minusSeconds(1));
		ReflectionTestUtils.setField(expired, "id", tokenId);
		when(passwordResetTokenRepository.findByTokenHash(tokenHash)).thenReturn(Optional.of(expired));
		assertThatThrownBy(() -> authService.resetPassword(new ResetPasswordRequest(rawToken, "MediQ2026!New")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.RESET_TOKEN_EXPIRED);

		PasswordResetToken valid = PasswordResetToken.issue(accountId, tokenHash, NOW.minusSeconds(60),
				NOW.plusSeconds(540));
		ReflectionTestUtils.setField(valid, "id", tokenId);
		when(passwordResetTokenRepository.findByTokenHash(tokenHash)).thenReturn(Optional.of(valid));
		when(userAccountService.findCredentialsById(accountId)).thenReturn(Optional.of(new AccountCredentialView(
				accountId, "duy@example.test", "duy1", "Duy", Role.NORMAL_USER, AccountStatus.ACTIVE, true, false, null,
				"old-hash", (short) 5, NOW.plusSeconds(600), null, null)));
		when(passwordResetTokenRepository.markUsedIfUnused(tokenId, NOW)).thenReturn(1);
		when(passwordEncoder.encode("MediQ2026!New")).thenReturn("new-hash");

		MessageResponse response = authService.resetPassword(new ResetPasswordRequest(rawToken, "MediQ2026!New"));
		assertThat(response.message()).isEqualTo(AuthMapper.RESET_PASSWORD_SUCCESS_MESSAGE);
		verify(userAccountService).updatePasswordHash(accountId, "new-hash", true, true);
		verify(refreshSessionService).revokeAllForAccount(accountId, NOW);
	}

	@Test
	void changePasswordChecksCookieSamePasswordCurrentPasswordAndRevokesOnlyOtherFamilies() {
		UUID accountId = UUID.randomUUID();
		UUID currentFamilyId = UUID.randomUUID();

		assertThatThrownBy(() -> authService.changePassword(accountId, "  ",
				new ChangePasswordRequest("MediQ2026!", "MediQ2026!New")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.UNAUTHENTICATED);

		assertThatThrownBy(() -> authService.changePassword(accountId, "rt",
				new ChangePasswordRequest("MediQ2026!", "MediQ2026!")))
			.isInstanceOf(AppException.class)
			.satisfies(ex -> {
				AppException appEx = (AppException) ex;
				assertThat(appEx.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED);
				assertThat(appEx.getErrors()).singleElement().satisfies(item -> {
					assertThat(item.field()).isEqualTo("newPassword");
					assertThat(item.code()).isEqualTo(FieldErrorCode.PASSWORD_UNCHANGED);
				});
			});

		AccountCredentialView doctor = new AccountCredentialView(accountId, "doc@mediq.health", "doc1", "Dr A",
				Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE, true, false, null, "current-hash", (short) 0, null, null,
				null);
		when(userAccountService.findCredentialsById(accountId)).thenReturn(Optional.of(doctor));
		when(refreshSessionService.requireActiveSessionFamily(accountId, "rt")).thenReturn(currentFamilyId);
		when(passwordEncoder.matches("WrongPass!", "current-hash")).thenReturn(false);

		assertThatThrownBy(() -> authService.changePassword(accountId, "rt",
				new ChangePasswordRequest("WrongPass!", "MediQ2026!New")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(UserErrorCode.INVALID_PASSWORD);
		verify(passwordConfirmationLimiter).registerAttempt(accountId);
		verify(passwordConfirmationLimiter, never()).reset(any());
		verify(userAccountService, never()).updatePasswordHash(any(), any(), eq(false), eq(false));
		verify(refreshSessionService, never()).revokeOtherFamilies(any(), any(), any());

		when(passwordEncoder.matches("MediQ2026!", "current-hash")).thenReturn(true);
		when(passwordEncoder.encode("MediQ2026!New")).thenReturn("new-hash");
		authService.changePassword(accountId, "rt", new ChangePasswordRequest("MediQ2026!", "MediQ2026!New"));
		verify(userAccountService).updatePasswordHash(accountId, "new-hash", false, false);
		verify(refreshSessionService).revokeOtherFamilies(accountId, currentFamilyId, NOW);
		verify(passwordConfirmationLimiter).reset(accountId);
	}

	@Test
	void changePasswordIsRefusedWith429WhileTheAccountIsBlockedAndNeverChecksThePassword() {
		UUID accountId = UUID.randomUUID();
		AccountCredentialView user = new AccountCredentialView(accountId, "duy@example.test", "duy_nguyen",
				"Nguyễn Duy", Role.NORMAL_USER, AccountStatus.ACTIVE, true, false, null, "current-hash", (short) 0,
				null, null, null);
		when(userAccountService.findCredentialsById(accountId)).thenReturn(Optional.of(user));
		when(refreshSessionService.requireActiveSessionFamily(accountId, "rt")).thenReturn(UUID.randomUUID());
		when(passwordConfirmationLimiter.registerAttempt(accountId)).thenReturn(OptionalLong.of(120L));

		assertThatThrownBy(() -> authService.changePassword(accountId, "rt",
				new ChangePasswordRequest("MediQ2026!", "MediQ2026!New")))
			.isInstanceOfSatisfying(AppException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.TOO_MANY_REQUESTS);
				assertThat(ex.getDetails()).containsEntry("retryAfterSeconds", 120L);
			});

		verifyNoInteractions(passwordEncoder);
		verify(passwordConfirmationLimiter, never()).reset(any());
		verify(userAccountService, never()).updatePasswordHash(any(), any(), eq(false), eq(false));
	}

	@Test
	void manageTwoFactorHandlesSetupEnableDisableAndRejectsAdminDisable() {
		UUID userId = UUID.randomUUID();
		AccountCredentialView disabledUser = new AccountCredentialView(userId, "duy@example.test", "duy_nguyen",
				"Duy", Role.NORMAL_USER, AccountStatus.ACTIVE, true, false, null, "pwd-hash", (short) 0, null, null,
				null);
		when(userAccountService.findCredentialsById(userId)).thenReturn(Optional.of(disabledUser));
		when(totpService.generateSecret()).thenReturn("JBSWY3DPEHPK3PXP");
		when(totpSecretCipher.encrypt("JBSWY3DPEHPK3PXP")).thenReturn("v1:enc-secret");
		when(totpService.buildOtpAuthUri("duy_nguyen", "JBSWY3DPEHPK3PXP")).thenReturn("otpauth://totp/MediQ:duy");

		TwoFactorResponse setup = authService.manageTwoFactor(userId, new TwoFactorRequest(TwoFactorAction.SETUP, null, null));
		assertThat(setup.action()).isEqualTo(TwoFactorAction.SETUP);
		assertThat(setup.twoFactorEnabled()).isFalse();
		assertThat(setup.secret()).isEqualTo("JBSWY3DPEHPK3PXP");
		assertThat(setup.message()).isNull();
		verify(twoFactorStateStore).savePendingSetupSecret(userId, "v1:enc-secret", Duration.ofMinutes(10));

		when(passwordEncoder.matches("MediQ2026!", "pwd-hash")).thenReturn(true);
		when(twoFactorStateStore.findPendingSetupSecret(userId)).thenReturn(Optional.of("v1:enc-secret"));
		when(totpSecretCipher.decrypt("v1:enc-secret")).thenReturn("JBSWY3DPEHPK3PXP");
		when(totpService.verifyCode("JBSWY3DPEHPK3PXP", "012345", NOW)).thenReturn(true);

		TwoFactorResponse enabled = authService.manageTwoFactor(userId,
				new TwoFactorRequest(TwoFactorAction.ENABLE, "MediQ2026!", "012345"));
		assertThat(enabled.twoFactorEnabled()).isTrue();
		assertThat(enabled.message()).isEqualTo(AuthMapper.TWO_FACTOR_ENABLED_MESSAGE);
		verify(userAccountService).enableTwoFactor(userId, "v1:enc-secret");
		verify(twoFactorStateStore).clearPendingSetupSecret(userId);

		// Already-enabled user calling SETUP must not leak existing secret.
		AccountCredentialView enabledUser = new AccountCredentialView(userId, "duy@example.test", "duy_nguyen",
				"Duy", Role.NORMAL_USER, AccountStatus.ACTIVE, true, true, "v1:enc-secret", "pwd-hash", (short) 0, null,
				null, null);
		when(userAccountService.findCredentialsById(userId)).thenReturn(Optional.of(enabledUser));
		TwoFactorResponse alreadyEnabled = authService.manageTwoFactor(userId,
				new TwoFactorRequest(TwoFactorAction.SETUP, null, null));
		assertThat(alreadyEnabled.twoFactorEnabled()).isTrue();
		assertThat(alreadyEnabled.secret()).isNull();
		assertThat(alreadyEnabled.message()).isEqualTo(AuthMapper.TWO_FACTOR_ALREADY_ENABLED_MESSAGE);

		// ADMIN cannot disable 2FA (BR-02, UC-AUTH-007.1).
		UUID adminId = UUID.randomUUID();
		AccountCredentialView admin = new AccountCredentialView(adminId, "admin@mediq.health", "admin", "Admin",
				Role.ADMIN, AccountStatus.ACTIVE, true, true, "v1:admin-sec", "pwd-hash", (short) 0, null, null, null);
		when(userAccountService.findCredentialsById(adminId)).thenReturn(Optional.of(admin));
		assertThatThrownBy(() -> authService.manageTwoFactor(adminId,
				new TwoFactorRequest(TwoFactorAction.DISABLE, "MediQ2026!", "654321")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED);
	}

	@Test
	void loginIssuesTwoFactorChallengeAndVerifyTwoFactorCancelsAtFifthWrongCodeThenIssuesSessionOnMatch() {
		UUID accountId = UUID.randomUUID();
		AccountCredentialView twoFactorAccount = new AccountCredentialView(accountId, "admin@mediq.health", "admin",
				"Admin", Role.ADMIN, AccountStatus.ACTIVE, true, true, "v1:enc-secret", "pwd-hash", (short) 0, null,
				null, null);
		when(userAccountService.findCredentialsByEmail("admin@mediq.health")).thenReturn(Optional.of(twoFactorAccount));
		when(passwordEncoder.matches("MediQ2026!", "pwd-hash")).thenReturn(true);

		LoginOutcome outcome = authService.login(new LoginRequest("Admin@mediq.health", "MediQ2026!"),
				ClientMetadata.empty());
		assertThat(outcome).isInstanceOf(LoginOutcome.TwoFactorRequired.class);
		LoginOutcome.TwoFactorRequired pending = (LoginOutcome.TwoFactorRequired) outcome;
		assertThat(pending.challenge().requiresTwoFactor()).isTrue();
		assertThat(pending.challenge().expiresIn()).isEqualTo(300L);
		verify(twoFactorStateStore).saveLoginChallenge(anyString(), eq(accountId), eq(Duration.ofMinutes(5)));
		verifyNoInteractions(refreshSessionService);

		String rawChallenge = pending.challenge().challengeToken();
		String challengeHash = TokenHashUtils.sha256Hex(rawChallenge);
		when(twoFactorStateStore.findLoginChallengeAccountId(challengeHash)).thenReturn(Optional.of(accountId));
		when(userAccountService.findCredentialsById(accountId)).thenReturn(Optional.of(twoFactorAccount));
		when(totpSecretCipher.decrypt("v1:enc-secret")).thenReturn("JBSWY3DPEHPK3PXP");

		// Attempts 1..4 return TOTP_INVALID without cancelling challenge; 5th cancels challenge and records failure.
		when(totpService.verifyCode("JBSWY3DPEHPK3PXP", "999999", NOW)).thenReturn(false);
		when(twoFactorStateStore.incrementLoginChallengeFailures(challengeHash)).thenReturn(1L, 5L);

		assertThatThrownBy(() -> authService.verifyTwoFactor(new VerifyTwoFactorRequest(rawChallenge, "999999"),
				ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.TOTP_INVALID);
		verify(twoFactorStateStore, never()).consumeLoginChallenge(challengeHash);

		assertThatThrownBy(() -> authService.verifyTwoFactor(new VerifyTwoFactorRequest(rawChallenge, "999999"),
				ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.CHALLENGE_EXPIRED);
		verify(twoFactorStateStore).consumeLoginChallenge(challengeHash);
		verify(userAccountService).recordFailedLoginAttempt(accountId);

		// Valid TOTP consumes challenge once and delegates session issuance.
		SessionTokenPair expectedSession = new SessionTokenPair(
				new SessionResponse("access-jwt", "Bearer", 900L, Role.ADMIN), "refresh-jwt");
		when(totpService.verifyCode("JBSWY3DPEHPK3PXP", "123456", NOW)).thenReturn(true);
		when(twoFactorStateStore.consumeLoginChallenge(challengeHash)).thenReturn(true);
		when(refreshSessionService.issueNewSession(twoFactorAccount, ClientMetadata.empty())).thenReturn(expectedSession);

		assertThat(authService.verifyTwoFactor(new VerifyTwoFactorRequest(rawChallenge, "123456"),
				ClientMetadata.empty()))
			.isEqualTo(expectedSession);
	}

}
