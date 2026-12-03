package com.mediq.user;

import com.mediq.common.api.ErrorCode;

import org.springframework.http.HttpStatus;

/** Error codes of the USR module (SRS 3.1.4.4). */
public enum UserErrorCode implements ErrorCode {

	/** Wrong confirmation password on account deletion, or wrong current password on password change. */
	INVALID_PASSWORD(HttpStatus.FORBIDDEN, "Mật khẩu hiện tại không đúng. Vui lòng thử lại.");

	private final HttpStatus status;
	private final String defaultMessage;

	UserErrorCode(HttpStatus status, String defaultMessage) {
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
