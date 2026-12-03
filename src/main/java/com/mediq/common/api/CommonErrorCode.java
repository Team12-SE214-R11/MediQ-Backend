package com.mediq.common.api;

import org.springframework.http.HttpStatus;

/** System-wide error codes usable by every module (SRS 3.1.4.4). */
public enum CommonErrorCode implements ErrorCode {

	MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "Yêu cầu không đúng cấu trúc. Vui lòng kiểm tra lại dữ liệu gửi lên."),

	UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập để tiếp tục."),
	TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Phiên đăng nhập không hợp lệ. Vui lòng đăng nhập lại."),
	TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại."),
	TOKEN_REVOKED(HttpStatus.UNAUTHORIZED, "Phiên đăng nhập đã bị thu hồi. Vui lòng đăng nhập lại."),

	ROLE_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Tài khoản của bạn không được phép thực hiện chức năng này."),
	NOT_OWNER(HttpStatus.FORBIDDEN, "Bạn chỉ được thao tác trên dữ liệu của chính mình."),
	/** Origin/Referer check failed, or a refusal the contract reports as plain FORBIDDEN (API-AUTH-05, 06, 17). */
	FORBIDDEN(HttpStatus.FORBIDDEN, "Yêu cầu không được phép."),

	NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy tài nguyên yêu cầu hoặc tài nguyên đã bị xoá."),

	/** Always carries {@code errors[]}. */
	VALIDATION_FAILED(HttpStatus.UNPROCESSABLE_CONTENT,
			"Dữ liệu không hợp lệ. Vui lòng kiểm tra lại các trường được đánh dấu."),

	/** details: {@code retryAfterSeconds}. */
	TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "Bạn thao tác quá nhanh. Vui lòng thử lại sau."),

	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Đã xảy ra lỗi nội bộ. Vui lòng thử lại sau.");

	private final HttpStatus status;
	private final String defaultMessage;

	CommonErrorCode(HttpStatus status, String defaultMessage) {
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
