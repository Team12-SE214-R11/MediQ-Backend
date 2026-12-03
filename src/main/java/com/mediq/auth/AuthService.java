package com.mediq.auth;

import java.util.UUID;

import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.PasskeyChallengeOptions;
import com.mediq.auth.dto.PasskeyChallengePurpose;
import com.mediq.auth.dto.PasskeyListResponse;
import com.mediq.auth.dto.PasskeyLoginRequest;
import com.mediq.auth.dto.PasskeySummary;
import com.mediq.auth.dto.PendingTwoFactorResponse;
import com.mediq.auth.dto.RegisterPasskeyRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.RenamePasskeyRequest;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.ResetPasswordRequest;
import com.mediq.auth.dto.SessionResponse;
import com.mediq.auth.dto.TwoFactorRequest;
import com.mediq.auth.dto.TwoFactorResponse;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.auth.dto.VerifyTwoFactorRequest;
import com.mediq.common.api.MessageResponse;

/** Authentication, session management, and account verification operations (FR-01). */
public interface AuthService {

	/** Creates an unverified account and queues its 24-hour verification email (UC-AUTH-001). */
	RegisterResponse register(RegisterRequest request);

	/** Validates and consumes a verification token to mark the account email verified (UC-AUTH-002.1). */
	MessageResponse verifyEmail(VerifyEmailRequest request);

	/** Re-issues a verification token within rate limits without exposing missing emails (UC-AUTH-002.2). */
	MessageResponse resendVerification(ResendVerificationRequest request);

	/** Verifies email/password credentials and issues either session tokens or a 2FA challenge (UC-AUTH-003). */
	LoginOutcome login(LoginRequest request, ClientMetadata metadata);

	/** Rotates an active Refresh Token within its session family and revokes the family on reuse (UC-AUTH-005). */
	SessionTokenPair refresh(String rawRefreshToken, ClientMetadata metadata);

	/** Revokes the caller's current Refresh Token session after verifying account ownership (UC-AUTH-004). */
	void logout(UUID accountId, String rawRefreshToken);

	/** Queues a 10-minute password reset email for eligible accounts while returning a generic 200 (UC-AUTH-006). */
	MessageResponse forgotPassword(ForgotPasswordRequest request);

	/** Consumes a password reset token, updates the password hash, unlocks login, and revokes all sessions (UC-AUTH-006). */
	MessageResponse resetPassword(ResetPasswordRequest request);

	/** Updates the signed-in user's password and revokes all other session families (UC-AUTH-012). */
	void changePassword(UUID accountId, String currentRefreshToken, ChangePasswordRequest request);

	/** Executes {@code SETUP}, {@code ENABLE}, or {@code DISABLE} TOTP 2FA actions for the signed-in user (UC-AUTH-007.1). */
	TwoFactorResponse manageTwoFactor(UUID accountId, TwoFactorRequest request);

	/** Validates a 2FA login challenge and TOTP code to complete sign-in and issue tokens (UC-AUTH-007.2). */
	SessionTokenPair verifyTwoFactor(VerifyTwoFactorRequest request, ClientMetadata metadata);

	/** Issues single-use WebAuthn options for either login or registration (UC-AUTH-008.1, UC-AUTH-008.2). */
	PasskeyChallengeOptions createPasskeyChallenge(PasskeyChallengePurpose purpose, UUID accountIdOrNull);

	/** Verifies WebAuthn attestation and persists a new Passkey for the signed-in user (UC-AUTH-008.1). */
	PasskeySummary registerPasskey(UUID accountId, RegisterPasskeyRequest request);

	/** Verifies WebAuthn assertion and issues session tokens without password or 2FA (UC-AUTH-008.2). */
	SessionTokenPair loginWithPasskey(PasskeyLoginRequest request, ClientMetadata metadata);

	/** Lists all Passkeys registered on the signed-in account (UC-AUTH-011.1). */
	PasskeyListResponse listPasskeys(UUID accountId);

	/** Renames a Passkey owned by the signed-in account (UC-AUTH-011.2). */
	PasskeySummary renamePasskey(UUID accountId, UUID passkeyId, RenamePasskeyRequest request);

	/** Permanently deletes a Passkey owned by the signed-in account (UC-AUTH-011.3). */
	void deletePasskey(UUID accountId, UUID passkeyId);

	/** Discriminates a complete login session from a pending 2FA challenge step (API-AUTH-04). */
	sealed interface LoginOutcome permits LoginOutcome.Authenticated, LoginOutcome.TwoFactorRequired {

		record Authenticated(SessionTokenPair session) implements LoginOutcome {
		}

		record TwoFactorRequired(PendingTwoFactorResponse challenge) implements LoginOutcome {
		}

	}

	/** Pairs the public session JSON payload with the raw Refresh Token placed in the HttpOnly cookie. */
	record SessionTokenPair(SessionResponse response, String refreshToken) {
	}

	/** Request metadata stored on {@code refresh_tokens} rows (never logged). */
	record ClientMetadata(String ipAddress, String userAgent) {

		private static final int MAX_IP_LENGTH = 45;
		private static final int MAX_USER_AGENT_LENGTH = 255;

		public ClientMetadata {
			ipAddress = sanitize(ipAddress, MAX_IP_LENGTH);
			userAgent = sanitize(userAgent, MAX_USER_AGENT_LENGTH);
		}

		public static ClientMetadata empty() {
			return new ClientMetadata(null, null);
		}

		private static String sanitize(String value, int maxLength) {
			if (value == null || value.isBlank()) {
				return null;
			}
			String trimmed = value.strip();
			return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
		}

	}

}
