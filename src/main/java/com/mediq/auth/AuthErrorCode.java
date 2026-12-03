package com.mediq.auth;

import com.mediq.common.api.ErrorCode;

import org.springframework.http.HttpStatus;

/** Error codes of the AUTH module (SRS 3.1.4.4). */
public enum AuthErrorCode implements ErrorCode {

	EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "Email đã được sử dụng. Vui lòng chọn địa chỉ email khác."),
	USERNAME_ALREADY_EXISTS(HttpStatus.CONFLICT, "Username đã được sử dụng. Vui lòng chọn username khác."),

	VERIFICATION_TOKEN_INVALID(HttpStatus.BAD_REQUEST,
			"Liên kết xác minh không hợp lệ. Vui lòng yêu cầu gửi lại email."),
	VERIFICATION_TOKEN_EXPIRED(HttpStatus.BAD_REQUEST,
			"Liên kết xác minh đã hết hạn 24 giờ. Vui lòng yêu cầu gửi lại email."),
	EMAIL_ALREADY_VERIFIED(HttpStatus.CONFLICT, "Email đã được xác minh. Bạn có thể đăng nhập."),

	/** Same message whether or not the email exists. */
	INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Thông tin đăng nhập không đúng. Vui lòng thử lại."),
	/** Return only after the password has been verified. */
	EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "Bạn cần xác minh email trước khi đăng nhập."),
	/** Return only after the password has been verified. details: {@code suspendedUntil} (null = indefinite). */
	ACCOUNT_SUSPENDED(HttpStatus.FORBIDDEN, "Tài khoản đang bị tạm khoá. Vui lòng thử lại sau thời hạn khoá."),
	/** details: {@code lockExpiresAt}. */
	ACCOUNT_LOCKED(HttpStatus.LOCKED, "Tạm thời không thể đăng nhập. Vui lòng thử lại sau 15 phút."),

	RESET_TOKEN_INVALID(HttpStatus.BAD_REQUEST,
			"Liên kết đặt lại mật khẩu không hợp lệ hoặc đã dùng. Vui lòng yêu cầu liên kết mới."),
	RESET_TOKEN_EXPIRED(HttpStatus.BAD_REQUEST,
			"Liên kết đặt lại mật khẩu đã hết hạn 10 phút. Vui lòng yêu cầu liên kết mới."),

	TOTP_INVALID(HttpStatus.UNAUTHORIZED, "Mã xác thực không đúng hoặc đã hết hiệu lực. Vui lòng lấy mã mới."),
	CHALLENGE_EXPIRED(HttpStatus.UNAUTHORIZED,
			"Phiên xác thực hai bước không hợp lệ hoặc đã hết hạn. Vui lòng đăng nhập lại."),

	CHALLENGE_INVALID(HttpStatus.BAD_REQUEST,
			"Thử thách Passkey không khớp, đã dùng hoặc đã hết hạn. Vui lòng bắt đầu lại."),
	PASSKEY_AUTH_FAILED(HttpStatus.UNAUTHORIZED,
			"Xác thực Passkey thất bại. Vui lòng thử lại hoặc đăng nhập bằng mật khẩu."),
	PASSKEY_REGISTRATION_FAILED(HttpStatus.BAD_REQUEST,
			"Không thể xác minh dữ liệu đăng ký Passkey. Vui lòng bắt đầu lại."),
	PASSKEY_LIMIT_REACHED(HttpStatus.CONFLICT,
			"Bạn đã có 10 Passkey. Vui lòng xoá một Passkey trước khi đăng ký thêm.");

	private final HttpStatus status;
	private final String defaultMessage;

	AuthErrorCode(HttpStatus status, String defaultMessage) {
		this.status = status;
		this.defaultMessage = defaultMessage;
	}

	@Override
	public HttpStatus status() {
		return status;
	}

	@Override
	public String defaultMessage() {
		return defaultMessage;
	}

}
