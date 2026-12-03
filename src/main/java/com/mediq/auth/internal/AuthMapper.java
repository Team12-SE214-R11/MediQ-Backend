package com.mediq.auth.internal;

import java.time.Duration;

import com.mediq.auth.dto.PendingTwoFactorResponse;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.SessionResponse;
import com.mediq.auth.dto.TwoFactorAction;
import com.mediq.auth.dto.TwoFactorResponse;
import com.mediq.common.api.MessageResponse;
import com.mediq.security.JwtTokenProvider.IssuedAccessToken;
import com.mediq.user.UserAccountService.AccountAuthView;

/** Maps authentication results and user views into {@code auth} response DTOs. */
final class AuthMapper {

	static final String REGISTER_SUCCESS_MESSAGE = "Đăng ký thành công. Vui lòng kiểm tra email để xác minh tài khoản.";
	static final String VERIFY_SUCCESS_MESSAGE = "Email đã được xác minh. Bạn có thể đăng nhập.";
	static final String RESEND_ACCEPTED_MESSAGE = "Nếu tài khoản đủ điều kiện, email xác minh mới đã được gửi. Vui lòng kiểm tra hộp thư.";
	static final String FORGOT_PASSWORD_ACCEPTED_MESSAGE = "Nếu email đã đăng ký và đủ điều kiện, liên kết đặt lại mật khẩu đã được gửi. Vui lòng kiểm tra hộp thư.";
	static final String RESET_PASSWORD_SUCCESS_MESSAGE = "Đã đặt lại mật khẩu. Vui lòng đăng nhập bằng mật khẩu mới.";
	static final String TWO_FACTOR_ALREADY_ENABLED_MESSAGE = "Xác thực hai yếu tố đã bật.";
	static final String TWO_FACTOR_ENABLED_MESSAGE = "Đã bật xác thực hai yếu tố.";
	static final String TWO_FACTOR_DISABLED_MESSAGE = "Đã tắt xác thực hai yếu tố.";
	private static final String BEARER_TOKEN_TYPE = "Bearer";

	private AuthMapper() {
	}

	/** Maps newly registered account state to the 201 response DTO. */
	static RegisterResponse toRegisterResponse(AccountAuthView account) {
		return new RegisterResponse(account.id(), account.role(), account.status(), account.emailVerified(),
				REGISTER_SUCCESS_MESSAGE);
	}

	/** Builds the generic success message after email verification. */
	static MessageResponse toVerifySuccessResponse() {
		return new MessageResponse(VERIFY_SUCCESS_MESSAGE);
	}

	/** Builds the anti-enumeration response for verification email resends. */
	static MessageResponse toResendAcceptedResponse() {
		return new MessageResponse(RESEND_ACCEPTED_MESSAGE);
	}

	/** Builds the anti-enumeration response for forgot-password requests. */
	static MessageResponse toForgotPasswordAcceptedResponse() {
		return new MessageResponse(FORGOT_PASSWORD_ACCEPTED_MESSAGE);
	}

	/** Builds the confirmation response after resetting the account password. */
	static MessageResponse toResetPasswordSuccessResponse() {
		return new MessageResponse(RESET_PASSWORD_SUCCESS_MESSAGE);
	}

	/** Maps an issued Access Token to the public Bearer {@link SessionResponse}. */
	static SessionResponse toSessionResponse(IssuedAccessToken accessToken) {
		long expiresIn = Math.max(0L, Duration.between(accessToken.issuedAt(), accessToken.expiresAt()).toSeconds());
		return new SessionResponse(accessToken.token(), BEARER_TOKEN_TYPE, expiresIn, accessToken.role());
	}

	/** Maps a 5-minute 2FA challenge token to {@link PendingTwoFactorResponse}. */
	static PendingTwoFactorResponse toPendingTwoFactorResponse(String challengeToken, long expiresInSeconds) {
		return new PendingTwoFactorResponse(true, challengeToken, expiresInSeconds);
	}

	/** Maps temporary Base32 secret and {@code otpauth} URI for {@code SETUP} when 2FA is disabled. */
	static TwoFactorResponse toTwoFactorSetupResponse(String secret, String otpauthUri) {
		return new TwoFactorResponse(TwoFactorAction.SETUP, false, secret, otpauthUri, null);
	}

	/** Maps status-only {@code SETUP} response when 2FA is already active. */
	static TwoFactorResponse toTwoFactorAlreadyEnabledResponse() {
		return new TwoFactorResponse(TwoFactorAction.SETUP, true, null, null, TWO_FACTOR_ALREADY_ENABLED_MESSAGE);
	}

	/** Builds confirmation response after enabling TOTP 2FA. */
	static TwoFactorResponse toTwoFactorEnabledResponse() {
		return new TwoFactorResponse(TwoFactorAction.ENABLE, true, null, null, TWO_FACTOR_ENABLED_MESSAGE);
	}

	/** Builds confirmation response after disabling TOTP 2FA. */
	static TwoFactorResponse toTwoFactorDisabledResponse() {
		return new TwoFactorResponse(TwoFactorAction.DISABLE, false, null, null, TWO_FACTOR_DISABLED_MESSAGE);
	}

}
