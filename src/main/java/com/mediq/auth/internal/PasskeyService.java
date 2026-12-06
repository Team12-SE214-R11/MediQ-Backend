package com.mediq.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Collections;
import java.util.UUID;

import com.mediq.auth.AuthErrorCode;
import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.PasskeyRepository;
import com.mediq.auth.WebAuthnChallengeStore;
import com.mediq.auth.dto.PasskeyChallengeOptions;
import com.mediq.auth.dto.PasskeyChallengePurpose;
import com.mediq.auth.dto.PasskeyListResponse;
import com.mediq.auth.dto.PasskeyLoginRequest;
import com.mediq.auth.dto.PasskeySummary;
import com.mediq.auth.dto.RegisterPasskeyRequest;
import com.mediq.auth.dto.RenamePasskeyRequest;
import com.mediq.auth.entity.Passkey;
import com.mediq.auth.internal.PasskeyCryptoVerifier.VerifiedRegistration;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.FieldErrorCode;
import com.mediq.security.Role;
import com.mediq.security.WebAuthnProperties;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService.AccountCredentialView;
import com.mediq.user.UserAccountService;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates WebAuthn Passkey challenge issuance, attestation registration, assertion sign-in, and Passkey
 * management (UC-AUTH-008.1, UC-AUTH-008.2, UC-AUTH-011.1..3).
 */
@Service
class PasskeyService {

	static final Duration CHALLENGE_TTL = Duration.ofMinutes(5);
	static final long MAX_PASSKEYS_PER_ACCOUNT = 10L;
	private static final int MAX_CREDENTIAL_ID_LENGTH = 255;

	private final PasskeyRepository passkeyRepository;
	private final WebAuthnChallengeStore challengeStore;
	private final PasskeyCryptoVerifier cryptoVerifier;
	private final UserAccountService userAccountService;
	private final RefreshSessionService refreshSessionService;
	private final WebAuthnProperties webAuthnProperties;
	private final Clock clock;

	PasskeyService(PasskeyRepository passkeyRepository, WebAuthnChallengeStore challengeStore,
			PasskeyCryptoVerifier cryptoVerifier, UserAccountService userAccountService,
			RefreshSessionService refreshSessionService, WebAuthnProperties webAuthnProperties, Clock clock) {
		this.passkeyRepository = passkeyRepository;
		this.challengeStore = challengeStore;
		this.cryptoVerifier = cryptoVerifier;
		this.userAccountService = userAccountService;
		this.refreshSessionService = refreshSessionService;
		this.webAuthnProperties = webAuthnProperties;
		this.clock = clock;
	}

	/** Issues a 5-minute single-use WebAuthn challenge for either discoverable login or Passkey registration. */
	@Transactional(readOnly = true)
	PasskeyChallengeOptions createChallenge(PasskeyChallengePurpose purpose, UUID accountId) {
		String rawChallenge = TokenHashUtils.generateOneTimeToken();
		String challengeHash = TokenHashUtils.sha256Hex(rawChallenge);

		if (purpose == PasskeyChallengePurpose.LOGIN) {
			challengeStore.saveChallenge(challengeHash, PasskeyChallengePurpose.LOGIN, null, webAuthnProperties.rpId(),
					CHALLENGE_TTL);
			return AuthMapper.toLoginPasskeyOptions(rawChallenge, webAuthnProperties.rpId(), CHALLENGE_TTL.toMillis());
		}

		if (accountId == null) {
			throw new AppException(CommonErrorCode.UNAUTHENTICATED);
		}
		AccountCredentialView account = requireActivePasskeyUser(accountId);
		if (passkeyRepository.countByAccountId(account.id()) >= MAX_PASSKEYS_PER_ACCOUNT) {
			throw new AppException(AuthErrorCode.PASSKEY_LIMIT_REACHED);
		}

		var existing = passkeyRepository.findAllByAccountIdOrderByCreatedAtAsc(account.id());
		challengeStore.saveChallenge(challengeHash, PasskeyChallengePurpose.REGISTER, account.id(),
				webAuthnProperties.rpId(), CHALLENGE_TTL);
		return AuthMapper.toRegisterPasskeyOptions(rawChallenge, webAuthnProperties.rpId(),
				webAuthnProperties.rpName(), account, existing, CHALLENGE_TTL.toMillis());
	}

	/** Verifies a WebAuthn attestation, enforces the 10-key limit, and saves the new Passkey for {@code accountId}. */
	@Transactional
	PasskeySummary registerPasskey(UUID accountId, RegisterPasskeyRequest request) {
		if (!request.credential().id().equals(request.credential().rawId())) {
			throw AppException.validation("credential.rawId", FieldErrorCode.INVALID_FORMAT);
		}
		if (request.name() != null && request.name().isBlank()) {
			throw AppException.validation("name", FieldErrorCode.BLANK);
		}

		AccountCredentialView account = requireActivePasskeyUser(accountId);
		if (passkeyRepository.countByAccountId(account.id()) >= MAX_PASSKEYS_PER_ACCOUNT) {
			throw new AppException(AuthErrorCode.PASSKEY_LIMIT_REACHED);
		}

		String challengeHash = TokenHashUtils.sha256Hex(request.challenge());
		if (!challengeStore.consumeChallenge(challengeHash, PasskeyChallengePurpose.REGISTER, account.id(),
				webAuthnProperties.rpId())) {
			throw new AppException(AuthErrorCode.CHALLENGE_INVALID);
		}

		VerifiedRegistration verified = cryptoVerifier.verifyRegistration(request.challenge(), request.credential());
		if (verified.credentialId().length() > MAX_CREDENTIAL_ID_LENGTH) {
			throw AppException.validation("credential.id", FieldErrorCode.MAX_LENGTH_EXCEEDED);
		}
		if (passkeyRepository.existsByCredentialId(verified.credentialId())) {
			throw new AppException(AuthErrorCode.PASSKEY_REGISTRATION_FAILED);
		}

		String resolvedName = request.name() != null ? request.name() : ("Passkey " + LocalDate.now(clock));
		Passkey passkey = Passkey.register(account.id(), resolvedName, verified.credentialId(),
				verified.publicKeyBase64Url(), verified.signCount(), verified.aaguid(), clock.instant());

		try {
			return AuthMapper.toPasskeySummary(passkeyRepository.saveAndFlush(passkey));
		}
		catch (DataIntegrityViolationException ex) {
			throw translatePasskeyConstraint(ex);
		}
	}

	/** Verifies a WebAuthn assertion signature and issues a full Access/Refresh session without TOTP or lockout checks. */
	@Transactional
	SessionTokenPair loginWithPasskey(PasskeyLoginRequest request, ClientMetadata metadata) {
		if (!request.credential().id().equals(request.credential().rawId())) {
			throw AppException.validation("credential.rawId", FieldErrorCode.INVALID_FORMAT);
		}

		String challengeHash = TokenHashUtils.sha256Hex(request.challenge());
		if (!challengeStore.consumeChallenge(challengeHash, PasskeyChallengePurpose.LOGIN, null,
				webAuthnProperties.rpId())) {
			throw new AppException(AuthErrorCode.CHALLENGE_INVALID);
		}

		Passkey passkey = passkeyRepository.findByCredentialId(request.credential().id())
			.orElseThrow(() -> new AppException(AuthErrorCode.PASSKEY_AUTH_FAILED));

		long nextSignCount = cryptoVerifier.verifyAuthentication(request.challenge(), request.credential(),
				passkey.getPublicKey(), passkey.getSignCount(), passkey.getAaguid());

		AccountCredentialView account = userAccountService.findCredentialsById(passkey.getAccountId()).orElse(null);
		if (account == null || account.status() == AccountStatus.DELETED) {
			throw new AppException(AuthErrorCode.PASSKEY_AUTH_FAILED);
		}
		if (account.role() == Role.ADMIN) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
		if (!account.emailVerified()) {
			throw new AppException(AuthErrorCode.EMAIL_NOT_VERIFIED);
		}
		if (account.status() == AccountStatus.SUSPENDED) {
			throw AppException.withDetails(AuthErrorCode.ACCOUNT_SUSPENDED,
					Collections.singletonMap("suspendedUntil", account.suspendedUntil()));
		}

		passkey.recordAssertion(nextSignCount, clock.instant());
		passkeyRepository.save(passkey);
		return refreshSessionService.issueNewSession(account, metadata);
	}

	/** Returns safe Passkey summaries owned by {@code accountId}. */
	@Transactional(readOnly = true)
	PasskeyListResponse listPasskeys(UUID accountId) {
		AccountCredentialView account = requireActivePasskeyUser(accountId);
		return AuthMapper.toPasskeyListResponse(passkeyRepository.findAllByAccountIdOrderByCreatedAtAsc(account.id()));
	}

	/** Renames a Passkey owned by {@code accountId}; returns {@code 404 NOT_FOUND} if absent or owned by another user. */
	@Transactional
	PasskeySummary renamePasskey(UUID accountId, UUID passkeyId, RenamePasskeyRequest request) {
		AccountCredentialView account = requireActivePasskeyUser(accountId);
		Passkey passkey = passkeyRepository.findByIdAndAccountId(passkeyId, account.id())
			.orElseThrow(AppException::notFound);
		passkey.rename(request.name());
		return AuthMapper.toPasskeySummary(passkeyRepository.save(passkey));
	}

	/** Permanently deletes a Passkey owned by {@code accountId} without revoking active sessions. */
	@Transactional
	void deletePasskey(UUID accountId, UUID passkeyId) {
		AccountCredentialView account = requireActivePasskeyUser(accountId);
		Passkey passkey = passkeyRepository.findByIdAndAccountId(passkeyId, account.id())
			.orElseThrow(AppException::notFound);
		passkeyRepository.delete(passkey);
	}

	/** Verifies the caller is an active, email-verified non-admin user permitted to manage Passkeys (BR-02). */
	private AccountCredentialView requireActivePasskeyUser(UUID accountId) {
		AccountCredentialView account = userAccountService.findCredentialsById(accountId).orElse(null);
		if (account == null || account.status() != AccountStatus.ACTIVE || !account.emailVerified()) {
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}
		if (account.role() == Role.ADMIN) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
		return account;
	}

	/** Maps trigger/unique constraint violations on {@code passkeys} to contract error codes. */
	private static RuntimeException translatePasskeyConstraint(DataIntegrityViolationException ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			String message = cause.getMessage();
			if (message != null) {
				if (message.contains("PASSKEY_LIMIT_REACHED")) {
					return new AppException(AuthErrorCode.PASSKEY_LIMIT_REACHED);
				}
				if (message.toLowerCase().contains("uq_passkeys_credential_id")) {
					return new AppException(AuthErrorCode.PASSKEY_REGISTRATION_FAILED);
				}
			}
		}
		return ex;
	}

}
