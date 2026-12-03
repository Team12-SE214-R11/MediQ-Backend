package com.mediq.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;

import com.mediq.auth.AuthErrorCode;
import com.mediq.auth.AuthService;
import com.mediq.auth.EmailVerificationToken;
import com.mediq.auth.EmailVerificationTokenRepository;
import com.mediq.auth.ResendVerificationRateLimiter;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.MessageResponse;
import com.mediq.common.mail.EmailOutboxService;
import com.mediq.user.AccountConflictException;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthServiceImpl implements AuthService {

	static final Duration VERIFICATION_TOKEN_TTL = Duration.ofHours(24);

	private final UserAccountService userAccountService;
	private final EmailVerificationTokenRepository verificationTokenRepository;
	private final EmailOutboxService emailOutboxService;
	private final ResendVerificationRateLimiter resendRateLimiter;
	private final PasswordEncoder passwordEncoder;
	private final Clock clock;

	public AuthServiceImpl(UserAccountService userAccountService,
			EmailVerificationTokenRepository verificationTokenRepository, EmailOutboxService emailOutboxService,
			ResendVerificationRateLimiter resendRateLimiter, PasswordEncoder passwordEncoder, Clock clock) {
		this.userAccountService = userAccountService;
		this.verificationTokenRepository = verificationTokenRepository;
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
		return AppException.withDetails(AuthErrorCode.ACCOUNT_SUSPENDED,
				Collections.singletonMap("suspendedUntil", account.suspendedUntil()));
	}

}
