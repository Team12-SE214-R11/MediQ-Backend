package com.mediq.moderation;

import com.mediq.common.api.ErrorCode;

import org.springframework.http.HttpStatus;

/** Error codes of the Administration and Moderation (ADM) module (SRS 3.1.4.4). */
public enum ModerationErrorCode implements ErrorCode {

	SELF_REPORT_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Bạn không thể báo cáo nội dung hoặc tài khoản của chính mình."),
	REPORT_ALREADY_EXISTS(HttpStatus.CONFLICT, "Bạn đã có báo cáo đang chờ xử lý cho đối tượng này."),
	INVALID_REPORT_STATE(HttpStatus.CONFLICT, "Trạng thái báo cáo đã thay đổi. Vui lòng tải lại báo cáo."),
	ACCOUNT_ALREADY_SUSPENDED(HttpStatus.CONFLICT, "Tài khoản đã bị tạm khoá. Vui lòng tải lại thông tin."),
	CANNOT_SUSPEND_SELF(HttpStatus.FORBIDDEN, "Bạn không thể tạm khoá tài khoản quản trị của chính mình."),
	ACCOUNT_NOT_SUSPENDED(HttpStatus.CONFLICT, "Tài khoản hiện không bị tạm khoá."),
	TAG_ALREADY_EXISTS(HttpStatus.CONFLICT, "Tên thẻ đã tồn tại. Vui lòng chọn tên khác.");

	private final HttpStatus status;
	private final String defaultMessage;

	ModerationErrorCode(HttpStatus status, String defaultMessage) {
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
