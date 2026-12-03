package com.mediq.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

import com.mediq.auth.AuthErrorCode;
import com.mediq.auth.AuthService;
import com.mediq.auth.EmailVerificationToken;
import com.mediq.auth.EmailVerificationTokenRepository;
import com.mediq.auth.PasswordResetToken;
import com.mediq.auth.PasswordResetTokenRepository;
import com.mediq.auth.ResendVerificationRateLimiter;
import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.ResetPasswordRequest;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.common.api.MessageResponse;
import com.mediq.common.mail.EmailOutboxService;
import com.mediq.security.Role;
import com.mediq.user.AccountConflictException;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.user.UserAccountService.AccountCredentialView;
import com.mediq.user.UserErrorCode;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthServiceImpl implements AuthService {

	static final Duration VERIFICATION_TOKEN_TTL = Duration.ofHours(24);
	static final Duration PASSWORD_RESET_TOKEN_TTL = Duration.ofMinutes(10);

	private final UserAccountService userAccountService;
	private final EmailVerificationTokenRepository verificationTokenRepository;
	private final PasswordResetTokenRepository passwordResetTokenRepository;
	private final RefreshSessionService refreshSessionService;
	private final EmailOutboxService emailOutboxService;
	private final ResendVerificationRateLimiter resendRateLimiter;
	private final PasswordEncoder passwordEncoder;
	private final Clock clock;

	public AuthServiceImpl(UserAccountService userAccountService,
			EmailVerificationTokenRepository verificationTokenRepository,
			PasswordResetTokenRepository passwordResetTokenRepository, RefreshSessionService refreshSessionService,
			EmailOutboxService emailOutboxService, ResendVerificationRateLimiter resendRateLimiter,
			PasswordEncoder passwordEncoder, Clock clock) {
		this.userAccountService = userAccountService;
		this.verificationTokenRepository = verificationTokenRepository;
		this.passwordResetTokenRepository = passwordResetTokenRepository;
		this.refreshSessionService = refreshSessionService;
		this.emailOutboxService = emailOutboxService;
		this.resendRateLimiter = resendRateLimiter;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
	}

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

	@Override
	@Transactional
	public MessageResponse resendVerification(ResendVerificationRequest request) {
		String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
		AccountAuthView account = userAccountService.findActiveOrSuspendedByEmail(normalizedEmail).orElse(null);
		if (account == null) {
			// Anti-enumeration (UC-AUTH-002.2 A1): return generic 200 without sending email.
			return AuthMapper.toResendAcceptedResponse();
		}

		if (account.status() == AccountStatus.SUSPENDED) {
			throw suspendedException(account);
		}
		if (account.emailVerified()) {
			throw new AppException(AuthErrorCode.EMAIL_ALREADY_VERIFIED);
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

	@Override
	public SessionTokenPair login(LoginRequest request, ClientMetadata metadata) {
		String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
		AccountCredentialView account = userAccountService.findCredentialsByEmail(normalizedEmail)
			.orElseThrow(() -> new AppException(AuthErrorCode.INVALID_CREDENTIALS));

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
			// Extension point for Phase 4 (UC-AUTH-007.2): 2FA accounts and ADMIN will return a 5-minute challenge token.
			throw new IllegalStateException("Two-factor login challenge is not implemented yet");
		}

		return refreshSessionService.issueNewSession(account, metadata);
	}

	@Override
	public SessionTokenPair refresh(String rawRefreshToken, ClientMetadata metadata) {
		return refreshSessionService.rotateSession(rawRefreshToken, metadata);
	}

	@Override
	public void logout(UUID accountId, String rawRefreshToken) {
		refreshSessionService.logoutSession(accountId, rawRefreshToken);
	}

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

		userAccountService.updatePasswordHash(account.id(), passwordEncoder.encode(request.newPassword()), true);
		refreshSessionService.revokeAllForAccount(account.id(), now);
		return AuthMapper.toResetPasswordSuccessResponse();
	}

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
		if (!passwordEncoder.matches(request.currentPassword(), account.passwordHash())) {
			throw new AppException(UserErrorCode.INVALID_PASSWORD);
		}

		Instant now = clock.instant();
		userAccountService.updatePasswordHash(accountId, passwordEncoder.encode(request.newPassword()), false);
		// Preserve the active session family while forcing all other sessions to re-authenticate (SD-AUTH-06).
		refreshSessionService.revokeOtherFamilies(accountId, currentFamilyId, now);
	}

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
