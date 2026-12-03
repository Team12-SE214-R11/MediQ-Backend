package com.mediq.auth.internal;

import java.time.Duration;

import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.SessionResponse;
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
	private static final String BEARER_TOKEN_TYPE = "Bearer";

	private AuthMapper() {
	}

	static RegisterResponse toRegisterResponse(AccountAuthView account) {
		return new RegisterResponse(account.id(), account.role(), account.status(), account.emailVerified(),
				REGISTER_SUCCESS_MESSAGE);
	}

	static MessageResponse toVerifySuccessResponse() {
		return new MessageResponse(VERIFY_SUCCESS_MESSAGE);
	}

	static MessageResponse toResendAcceptedResponse() {
		return new MessageResponse(RESEND_ACCEPTED_MESSAGE);
	}

	static MessageResponse toForgotPasswordAcceptedResponse() {
		return new MessageResponse(FORGOT_PASSWORD_ACCEPTED_MESSAGE);
	}

	static MessageResponse toResetPasswordSuccessResponse() {
		return new MessageResponse(RESET_PASSWORD_SUCCESS_MESSAGE);
	}

	static SessionResponse toSessionResponse(IssuedAccessToken accessToken) {
		long expiresIn = Math.max(0L, Duration.between(accessToken.issuedAt(), accessToken.expiresAt()).toSeconds());
		return new SessionResponse(accessToken.token(), BEARER_TOKEN_TYPE, expiresIn, accessToken.role());
	}

}
