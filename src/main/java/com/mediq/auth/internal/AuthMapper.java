package com.mediq.auth.internal;

import com.mediq.auth.dto.RegisterResponse;
import com.mediq.common.api.MessageResponse;
import com.mediq.user.UserAccountService.AccountAuthView;

/** Maps authentication results and user views into {@code auth} response DTOs. */
final class AuthMapper {

	static final String REGISTER_SUCCESS_MESSAGE = "Đăng ký thành công. Vui lòng kiểm tra email để xác minh tài khoản.";
	static final String VERIFY_SUCCESS_MESSAGE = "Email đã được xác minh. Bạn có thể đăng nhập.";
	static final String RESEND_ACCEPTED_MESSAGE = "Nếu tài khoản đủ điều kiện, email xác minh mới đã được gửi. Vui lòng kiểm tra hộp thư.";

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

}
