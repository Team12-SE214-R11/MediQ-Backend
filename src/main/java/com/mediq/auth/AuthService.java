package com.mediq.auth;

import java.util.UUID;

import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.ResetPasswordRequest;
import com.mediq.auth.dto.SessionResponse;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.common.api.MessageResponse;

/** Authentication, session management, and account verification operations (FR-01). */
public interface AuthService {

	RegisterResponse register(RegisterRequest request);

	MessageResponse verifyEmail(VerifyEmailRequest request);

	MessageResponse resendVerification(ResendVerificationRequest request);

	SessionTokenPair login(LoginRequest request, ClientMetadata metadata);

	SessionTokenPair refresh(String rawRefreshToken, ClientMetadata metadata);

	void logout(UUID accountId, String rawRefreshToken);

	MessageResponse forgotPassword(ForgotPasswordRequest request);

	MessageResponse resetPassword(ResetPasswordRequest request);

	void changePassword(UUID accountId, String currentRefreshToken, ChangePasswordRequest request);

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
