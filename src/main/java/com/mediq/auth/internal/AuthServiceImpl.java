package com.mediq.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

import com.mediq.auth.AuthErrorCode;
import com.mediq.auth.AuthService;
import com.mediq.auth.EmailVerificationTokenRepository;
import com.mediq.auth.PasswordResetTokenRepository;
import com.mediq.auth.ResendVerificationRateLimiter;
import com.mediq.auth.TwoFactorStateStore;
import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.PasskeyChallengeOptions;
import com.mediq.auth.dto.PasskeyChallengePurpose;
import com.mediq.auth.dto.PasskeyListResponse;
import com.mediq.auth.dto.PasskeyLoginRequest;
import com.mediq.auth.dto.PasskeySummary;
import com.mediq.auth.dto.RegisterPasskeyRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.RenamePasskeyRequest;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.ResetPasswordRequest;
import com.mediq.auth.dto.TwoFactorRequest;
import com.mediq.auth.dto.TwoFactorResponse;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.auth.dto.VerifyTwoFactorRequest;
import com.mediq.auth.entity.EmailVerificationToken;
import com.mediq.auth.entity.PasswordResetToken;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.FieldErrorItem;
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

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthServiceImpl implements AuthService {

	static final Duration VERIFICATION_TOKEN_TTL = Duration.ofHours(24);
	static final Duration PASSWORD_RESET_TOKEN_TTL = Duration.ofMinutes(10);
	static final Duration TWO_FACTOR_SETUP_TTL = Duration.ofMinutes(10);
	static final Duration TWO_FACTOR_CHALLENGE_TTL = Duration.ofMinutes(5);
	static final long MAX_TWO_FACTOR_CHALLENGE_ATTEMPTS = 5L;

	private final UserAccountService userAccountService;
	private final EmailVerificationTokenRepository verificationTokenRepository;
	private final PasswordResetTokenRepository passwordResetTokenRepository;
	private final RefreshSessionService refreshSessionService;
	private final EmailOutboxService emailOutboxService;
	private final ResendVerificationRateLimiter resendRateLimiter;
	private final TotpService totpService;
	private final TotpSecretCipher totpSecretCipher;
	private final TwoFactorStateStore twoFactorStateStore;
	private final PasskeyService passkeyService;
	private final PasswordEncoder passwordEncoder;
	private final String dummyPasswordHash;
	private final PasswordConfirmationLimiter passwordConfirmationLimiter;
	private final Clock clock;

	public AuthServiceImpl(UserAccountService userAccountService,
			EmailVerificationTokenRepository verificationTokenRepository,
			PasswordResetTokenRepository passwordResetTokenRepository, RefreshSessionService refreshSessionService,
			EmailOutboxService emailOutboxService, ResendVerificationRateLimiter resendRateLimiter,
			TotpService totpService, TotpSecretCipher totpSecretCipher, TwoFactorStateStore twoFactorStateStore,
			PasskeyService passkeyService, PasswordEncoder passwordEncoder,
			PasswordConfirmationLimiter passwordConfirmationLimiter, Clock clock) {
		this.userAccountService = userAccountService;
		this.verificationTokenRepository = verificationTokenRepository;
		this.passwordResetTokenRepository = passwordResetTokenRepository;
		this.refreshSessionService = refreshSessionService;
		this.emailOutboxService = emailOutboxService;
		this.resendRateLimiter = resendRateLimiter;
		this.totpService = totpService;
		this.totpSecretCipher = totpSecretCipher;
		this.twoFactorStateStore = twoFactorStateStore;
		this.passkeyService = passkeyService;
		this.passwordEncoder = passwordEncoder;
		this.dummyPasswordHash = passwordEncoder.encode(TokenHashUtils.generateOneTimeToken());
		this.passwordConfirmationLimiter = passwordConfirmationLimiter;
		this.clock = clock;
	}

	/** Validates uniqueness, creates an unverified {@code NORMAL_USER}, and queues a verification email. */
	@Override
	@Transactional
	public RegisterResponse register(RegisterRequest request) {
		String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
		String normalizedUsername = request.username().toLowerCase(Locale.ROOT);

		if (userAccountService.existsActiveByEmail(normalizedEmail)) {
			throw new AppException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
		}
		if (userAccountService.existsActiveByUsername(normalizedUsername)) {
			throw new AppException(AuthErrorCode.USERNAME_ALREADY_EXISTS);
		}

		String passwordHash = passwordEncoder.encode(request.password());
		AccountAuthView account;
		try {
			account = userAccountService.registerNormalUser(normalizedEmail, normalizedUsername,
					request.displayName(), passwordHash);
		}
		catch (AccountConflictException ex) {
			throw switch (ex.getField()) {
				case EMAIL -> new AppException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
				case USERNAME -> new AppException(AuthErrorCode.USERNAME_ALREADY_EXISTS);
			};
		}

		issueAndEnqueueVerification(account);

		return AuthMapper.toRegisterResponse(account);
	}

	/** Consumes a 24-hour verification token and activates email verification on the target account. */
	@Override
	@Transactional
	public MessageResponse verifyEmail(VerifyEmailRequest request) {
		String tokenHash = TokenHashUtils.sha256Hex(request.token());
		EmailVerificationToken token = verificationTokenRepository.findByTokenHash(tokenHash)
			.orElseThrow(() -> new AppException(AuthErrorCode.VERIFICATION_TOKEN_INVALID));

		if (token.getUsedAt() != null) {
			throw new AppException(AuthErrorCode.VERIFICATION_TOKEN_INVALID);
		}

		AccountAuthView account = userAccountService.findActiveOrSuspendedById(token.getAccountId())
			.orElseThrow(() -> new AppException(AuthErrorCode.VERIFICATION_TOKEN_INVALID));

		if (account.status() == AccountStatus.SUSPENDED) {
			throw suspendedException(account);
		}
		if (account.emailVerified()) {
			throw new AppException(AuthErrorCode.EMAIL_ALREADY_VERIFIED);
		}

		Instant now = clock.instant();
		if (!token.getExpiresAt().isAfter(now)) {
			throw new AppException(AuthErrorCode.VERIFICATION_TOKEN_EXPIRED);
		}

		int updated = verificationTokenRepository.markUsedIfUnused(token.getId(), now);
		if (updated != 1) {
			throw new AppException(AuthErrorCode.VERIFICATION_TOKEN_INVALID);
		}
		userAccountService.markEmailVerified(account.id());
		return AuthMapper.toVerifySuccessResponse();
	}

	/** Re-sends a verification email within per-account cooldown/hourly limits while hiding unknown emails. */
	@Override
	@Transactional
	public MessageResponse resendVerification(ResendVerificationRequest request) {
		String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
		AccountAuthView account = userAccountService.findActiveOrSuspendedByEmail(normalizedEmail).orElse(null);
		if (account == null || account.status() == AccountStatus.SUSPENDED || account.emailVerified()) {
			// Anti-enumeration (UC-AUTH-002.2 A1): unknown, suspended and already-verified emails all get the same 200, no email.
			return AuthMapper.toResendAcceptedResponse();
		}

		OptionalLong retryAfter = resendRateLimiter.checkAndRecord(account.id());
		if (retryAfter.isPresent()) {
			throw AppException.withDetails(CommonErrorCode.TOO_MANY_REQUESTS,
					Map.of("retryAfterSeconds", retryAfter.getAsLong()));
		}

		verificationTokenRepository.deleteUnusedByAccountId(account.id());
		issueAndEnqueueVerification(account);

		return AuthMapper.toResendAcceptedResponse();
	}

	/** Verifies lockout state, password hash, and account eligibility; returns session tokens or a 2FA challenge. */
	@Override
	public LoginOutcome login(LoginRequest request, ClientMetadata metadata) {
		String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
		AccountCredentialView account = userAccountService.findCredentialsByEmail(normalizedEmail).orElse(null);
		if (account == null) {
			// Missing and deleted accounts must incur the same password check as a wrong password (REQ-AUTH-003).
			passwordEncoder.matches(request.password(), dummyPasswordHash);
			throw new AppException(AuthErrorCode.INVALID_CREDENTIALS);
		}

		Instant now = clock.instant();
		if (account.lockedUntil() != null && account.lockedUntil().isAfter(now)) {
			throw lockedException(account.lockedUntil());
		}

		if (!passwordEncoder.matches(request.password(), account.passwordHash())) {
			// Record failed attempt in an independent transaction before throwing generic 401 (NFR-04.3, UC-AUTH-003 E3).
			userAccountService.recordFailedLoginAttempt(account.id());
			throw new AppException(AuthErrorCode.INVALID_CREDENTIALS);
		}

		// Account verification and suspension checks run strictly after password match to prevent status leaks.
		if (!account.emailVerified()) {
			throw new AppException(AuthErrorCode.EMAIL_NOT_VERIFIED);
		}
		if (account.status() == AccountStatus.SUSPENDED) {
			throw suspendedException(account.suspendedUntil());
		}
		if (account.status() != AccountStatus.ACTIVE) {
			throw new AppException(AuthErrorCode.INVALID_CREDENTIALS);
		}

		if (account.twoFactorEnabled()) {
			// Issue a 5-minute single-use challenge instead of session tokens (UC-AUTH-003 step 6, SD-AUTH-03).
			String rawChallenge = TokenHashUtils.generateOneTimeToken();
			twoFactorStateStore.saveLoginChallenge(TokenHashUtils.sha256Hex(rawChallenge), account.id(),
					TWO_FACTOR_CHALLENGE_TTL);
			return new LoginOutcome.TwoFactorRequired(
					AuthMapper.toPendingTwoFactorResponse(rawChallenge, TWO_FACTOR_CHALLENGE_TTL.toSeconds()));
		}

		return new LoginOutcome.Authenticated(refreshSessionService.issueNewSession(account, metadata));
	}

	/** Rotates the caller's Refresh Token cookie via {@link RefreshSessionService}. */
	@Override
	public SessionTokenPair refresh(String rawRefreshToken, ClientMetadata metadata) {
		return refreshSessionService.rotateSession(rawRefreshToken, metadata);
	}

	/** Revokes the active session's Refresh Token owned by {@code accountId}. */
	@Override
	public void logout(UUID accountId, String rawRefreshToken) {
		refreshSessionService.logoutSession(accountId, rawRefreshToken);
	}

	/** Creates a single-use 10-minute password reset email for verified active accounts without leaking status. */
	@Override
	@Transactional
	public MessageResponse forgotPassword(ForgotPasswordRequest request) {
		String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
		AccountCredentialView account = userAccountService.findCredentialsByEmail(normalizedEmail).orElse(null);
		if (account == null || account.status() != AccountStatus.ACTIVE || !account.emailVerified()) {
			// Anti-enumeration (UC-AUTH-006 A1): return generic 200 without revealing account existence or state.
			return AuthMapper.toForgotPasswordAcceptedResponse();
		}

		passwordResetTokenRepository.deleteUnusedByAccountId(account.id());
		Instant now = clock.instant();
		Instant expiresAt = now.plus(PASSWORD_RESET_TOKEN_TTL);
		String rawToken = TokenHashUtils.generateOneTimeToken();
		passwordResetTokenRepository
			.save(PasswordResetToken.issue(account.id(), TokenHashUtils.sha256Hex(rawToken), now, expiresAt));
		emailOutboxService.enqueuePasswordResetEmail(account.id(), account.email(), account.displayName(), rawToken,
				expiresAt);
		return AuthMapper.toForgotPasswordAcceptedResponse();
	}

	/** Consumes a password reset token, updates the password hash, resets lockout, and revokes all sessions. */
	@Override
	@Transactional
	public MessageResponse resetPassword(ResetPasswordRequest request) {
		PasswordResetToken token = passwordResetTokenRepository.findByTokenHash(TokenHashUtils.sha256Hex(request.token()))
			.orElseThrow(() -> new AppException(AuthErrorCode.RESET_TOKEN_INVALID));

		if (token.getUsedAt() != null) {
			throw new AppException(AuthErrorCode.RESET_TOKEN_INVALID);
		}

		Instant now = clock.instant();
		if (!token.getExpiresAt().isAfter(now)) {
			throw new AppException(AuthErrorCode.RESET_TOKEN_EXPIRED);
		}

		AccountCredentialView account = userAccountService.findCredentialsById(token.getAccountId()).orElse(null);
		if (account == null || account.status() != AccountStatus.ACTIVE || !account.emailVerified()) {
			throw new AppException(AuthErrorCode.RESET_TOKEN_INVALID);
		}

		if (passwordResetTokenRepository.markUsedIfUnused(token.getId(), now) != 1) {
			throw new AppException(AuthErrorCode.RESET_TOKEN_INVALID);
		}

		userAccountService.updatePasswordHash(account.id(), passwordEncoder.encode(request.newPassword()), true, true);
		refreshSessionService.revokeAllForAccount(account.id(), now);
		return AuthMapper.toResetPasswordSuccessResponse();
	}

	/** Verifies the current password and session cookie, updates password hash, and revokes other sessions. */
	@Override
	@Transactional
	public void changePassword(UUID accountId, String currentRefreshToken, ChangePasswordRequest request) {
		if (currentRefreshToken == null || currentRefreshToken.isBlank()) {
			throw new AppException(CommonErrorCode.UNAUTHENTICATED);
		}
		if (request.newPassword().equals(request.currentPassword())) {
			throw AppException.validation("newPassword", FieldErrorCode.PASSWORD_UNCHANGED);
		}

		AccountCredentialView account = userAccountService.findCredentialsById(accountId).orElse(null);
		if (account == null || account.status() != AccountStatus.ACTIVE || !account.emailVerified()) {
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}
		if (account.role() == Role.ADMIN) {
			throw new AppException(CommonErrorCode.FORBIDDEN);
		}

		UUID currentFamilyId = refreshSessionService.requireActiveSessionFamily(accountId, currentRefreshToken);
		OptionalLong blockedFor = passwordConfirmationLimiter.registerAttempt(accountId);
		if (blockedFor.isPresent()) {
			throw AppException.withDetails(CommonErrorCode.TOO_MANY_REQUESTS,
					Map.of("retryAfterSeconds", blockedFor.getAsLong()));
		}
		if (!passwordEncoder.matches(request.currentPassword(), account.passwordHash())) {
			throw new AppException(UserErrorCode.INVALID_PASSWORD);
		}
		passwordConfirmationLimiter.reset(accountId);

		Instant now = clock.instant();
		userAccountService.updatePasswordHash(accountId, passwordEncoder.encode(request.newPassword()), false, false);
		// Preserve the active session family while forcing all other sessions to re-authenticate (SD-AUTH-06).
		refreshSessionService.revokeOtherFamilies(accountId, currentFamilyId, now);
	}

	/** Routes authenticated 2FA management requests ({@code SETUP}, {@code ENABLE}, {@code DISABLE}). */
	@Override
	@Transactional
	public TwoFactorResponse manageTwoFactor(UUID accountId, TwoFactorRequest request) {
		AccountCredentialView account = userAccountService.findCredentialsById(accountId).orElse(null);
		if (account == null || account.status() != AccountStatus.ACTIVE || !account.emailVerified()) {
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}

		return switch (request.action()) {
			case SETUP -> setupTwoFactor(account);
			case ENABLE -> enableTwoFactor(account, request);
			case DISABLE -> disableTwoFactor(account, request);
		};
	}

	/** Validates the pending 2FA challenge and TOTP code, cancelling the challenge at 5 failed attempts. */
	@Override
	public SessionTokenPair verifyTwoFactor(VerifyTwoFactorRequest request, ClientMetadata metadata) {
		String challengeHash = TokenHashUtils.sha256Hex(request.challengeToken());
		UUID accountId = twoFactorStateStore.findLoginChallengeAccountId(challengeHash)
			.orElseThrow(() -> new AppException(AuthErrorCode.CHALLENGE_EXPIRED));

		AccountCredentialView account = userAccountService.findCredentialsById(accountId).orElse(null);
		if (account == null || account.status() == AccountStatus.DELETED || !account.emailVerified()) {
			twoFactorStateStore.consumeLoginChallenge(challengeHash);
			throw new AppException(AuthErrorCode.CHALLENGE_EXPIRED);
		}
		if (account.status() == AccountStatus.SUSPENDED) {
			throw suspendedException(account.suspendedUntil());
		}

		Instant now = clock.instant();
		if (account.lockedUntil() != null && account.lockedUntil().isAfter(now)) {
			throw lockedException(account.lockedUntil());
		}
		if (!account.twoFactorEnabled() || account.totpSecret() == null) {
			twoFactorStateStore.consumeLoginChallenge(challengeHash);
			throw new AppException(AuthErrorCode.CHALLENGE_EXPIRED);
		}

		String plainSecret = totpSecretCipher.decrypt(account.totpSecret());
		if (!totpService.verifyCode(plainSecret, request.totpCode(), now)) {
			long failures = twoFactorStateStore.incrementLoginChallengeFailures(challengeHash);
			if (failures >= MAX_TWO_FACTOR_CHALLENGE_ATTEMPTS) {
				// Cancel challenge after 5 failed TOTP attempts and feed into global login lockout (NFR-04.3, SD-AUTH-03).
				twoFactorStateStore.consumeLoginChallenge(challengeHash);
				userAccountService.recordFailedLoginAttempt(account.id());
				throw new AppException(AuthErrorCode.CHALLENGE_EXPIRED);
			}
			throw new AppException(AuthErrorCode.TOTP_INVALID);
		}

		if (!twoFactorStateStore.consumeLoginChallenge(challengeHash)) {
			throw new AppException(AuthErrorCode.CHALLENGE_EXPIRED);
		}
		return refreshSessionService.issueNewSession(account, metadata);
	}

	/** Delegates WebAuthn challenge issuance to {@link PasskeyService}. */
	@Override
	public PasskeyChallengeOptions createPasskeyChallenge(PasskeyChallengePurpose purpose, UUID accountIdOrNull) {
		return passkeyService.createChallenge(purpose, accountIdOrNull);
	}

	/** Delegates WebAuthn Passkey registration to {@link PasskeyService}. */
	@Override
	public PasskeySummary registerPasskey(UUID accountId, RegisterPasskeyRequest request) {
		return passkeyService.registerPasskey(accountId, request);
	}

	/** Delegates WebAuthn Passkey login to {@link PasskeyService}. */
	@Override
	public SessionTokenPair loginWithPasskey(PasskeyLoginRequest request, ClientMetadata metadata) {
		return passkeyService.loginWithPasskey(request, metadata);
	}

	/** Delegates Passkey listing to {@link PasskeyService}. */
	@Override
	public PasskeyListResponse listPasskeys(UUID accountId) {
		return passkeyService.listPasskeys(accountId);
	}

	/** Delegates Passkey renaming to {@link PasskeyService}. */
	@Override
	public PasskeySummary renamePasskey(UUID accountId, UUID passkeyId, RenamePasskeyRequest request) {
		return passkeyService.renamePasskey(accountId, passkeyId, request);
	}

	/** Delegates Passkey deletion to {@link PasskeyService}. */
	@Override
	public void deletePasskey(UUID accountId, UUID passkeyId) {
		passkeyService.deletePasskey(accountId, passkeyId);
	}

	/** Generates and caches a temporary encrypted Base32 secret when 2FA is not yet active. */
	private TwoFactorResponse setupTwoFactor(AccountCredentialView account) {
		if (account.twoFactorEnabled()) {
			// Never expose an already active TOTP secret via SETUP (API-AUTH-09).
			return AuthMapper.toTwoFactorAlreadyEnabledResponse();
		}
		String base32Secret = totpService.generateSecret();
		twoFactorStateStore.savePendingSetupSecret(account.id(), totpSecretCipher.encrypt(base32Secret),
				TWO_FACTOR_SETUP_TTL);
		String otpauthUri = totpService.buildOtpAuthUri(account.username(), base32Secret);
		return AuthMapper.toTwoFactorSetupResponse(base32Secret, otpauthUri);
	}

	/** Verifies password and a TOTP code against the pending setup secret before enabling 2FA. */
	private TwoFactorResponse enableTwoFactor(AccountCredentialView account, TwoFactorRequest request) {
		validatePasswordAndTotpFields(request);
		verifyCurrentPasswordForTwoFactor(request.currentPassword(), account.passwordHash());

		String encryptedSecret = twoFactorStateStore.findPendingSetupSecret(account.id())
			.orElseThrow(() -> new AppException(AuthErrorCode.TOTP_INVALID));
		String plainSecret = totpSecretCipher.decrypt(encryptedSecret);
		if (!totpService.verifyCode(plainSecret, request.totpCode(), clock.instant())) {
			throw new AppException(AuthErrorCode.TOTP_INVALID);
		}

		userAccountService.enableTwoFactor(account.id(), encryptedSecret);
		twoFactorStateStore.clearPendingSetupSecret(account.id());
		return AuthMapper.toTwoFactorEnabledResponse();
	}

	/** Disables 2FA for non-admin accounts after verifying current password and an active TOTP code. */
	private TwoFactorResponse disableTwoFactor(AccountCredentialView account, TwoFactorRequest request) {
		// ADMIN accounts must always enforce 2FA and cannot disable it (BR-02, UC-AUTH-007.1).
		if (account.role() == Role.ADMIN) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
		validatePasswordAndTotpFields(request);
		verifyCurrentPasswordForTwoFactor(request.currentPassword(), account.passwordHash());

		if (!account.twoFactorEnabled() || account.totpSecret() == null) {
			throw new AppException(AuthErrorCode.TOTP_INVALID);
		}
		String plainSecret = totpSecretCipher.decrypt(account.totpSecret());
		if (!totpService.verifyCode(plainSecret, request.totpCode(), clock.instant())) {
			throw new AppException(AuthErrorCode.TOTP_INVALID);
		}

		userAccountService.disableTwoFactor(account.id());
		return AuthMapper.toTwoFactorDisabledResponse();
	}

	private void verifyCurrentPasswordForTwoFactor(String currentPassword, String passwordHash) {
		if (!passwordEncoder.matches(currentPassword, passwordHash)) {
			throw new AppException(AuthErrorCode.INVALID_CREDENTIALS);
		}
	}

	/** Enforces conditional requiredness and 6-digit formatting on {@code ENABLE} and {@code DISABLE}. */
	private static void validatePasswordAndTotpFields(TwoFactorRequest request) {
		List<FieldErrorItem> errors = new ArrayList<>();
		if (request.currentPassword() == null) {
			errors.add(FieldErrorItem.of("currentPassword", FieldErrorCode.REQUIRED));
		}
		else if (request.currentPassword().isBlank()) {
			errors.add(FieldErrorItem.of("currentPassword", FieldErrorCode.BLANK));
		}

		if (request.totpCode() == null) {
			errors.add(FieldErrorItem.of("totpCode", FieldErrorCode.REQUIRED));
		}
		else if (request.totpCode().isBlank()) {
			errors.add(FieldErrorItem.of("totpCode", FieldErrorCode.BLANK));
		}
		else if (!request.totpCode().matches("^[0-9]{6}$")) {
			errors.add(new FieldErrorItem("totpCode", FieldErrorCode.INVALID_FORMAT,
					"Mã TOTP phải gồm đúng 6 chữ số."));
		}

		if (!errors.isEmpty()) {
			throw AppException.validation(errors);
		}
	}

	/** Issues a fresh 24-hour verification token hash and enqueues the outbox email. */
	private void issueAndEnqueueVerification(AccountAuthView account) {
		Instant now = clock.instant();
		Instant expiresAt = now.plus(VERIFICATION_TOKEN_TTL);
		String rawToken = TokenHashUtils.generateOneTimeToken();
		String tokenHash = TokenHashUtils.sha256Hex(rawToken);
		verificationTokenRepository.save(EmailVerificationToken.issue(account.id(), tokenHash, now, expiresAt));
		emailOutboxService.enqueueVerificationEmail(account.id(), account.email(), account.displayName(), rawToken,
				expiresAt);
	}

	private static AppException suspendedException(AccountAuthView account) {
		return suspendedException(account.suspendedUntil());
	}

	private static AppException suspendedException(Instant suspendedUntil) {
		return AppException.withDetails(AuthErrorCode.ACCOUNT_SUSPENDED,
				Collections.singletonMap("suspendedUntil", suspendedUntil));
	}

	private static AppException lockedException(Instant lockExpiresAt) {
		return AppException.withDetails(AuthErrorCode.ACCOUNT_LOCKED, Map.of("lockExpiresAt", lockExpiresAt));
	}

}
