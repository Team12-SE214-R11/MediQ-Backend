package com.mediq.verification;

import com.mediq.common.api.ErrorCode;

import org.springframework.http.HttpStatus;

/** Error codes of the Doctor Verification (DV) module (SRS 3.1.4.4). */
public enum VerificationErrorCode implements ErrorCode {

	VERIFICATION_ALREADY_PENDING(HttpStatus.CONFLICT, "Tài khoản đã có hồ sơ đang chờ duyệt."),
	VERIFICATION_ALREADY_SUBMITTED(HttpStatus.CONFLICT,
			"Tài khoản đã từng nộp hồ sơ. Vui lòng dùng chức năng nộp lại."),
	RESUBMISSION_NOT_ALLOWED(HttpStatus.CONFLICT,
			"Tài khoản chưa có hồ sơ bị từ chối hoặc bị thu hồi. Vui lòng dùng chức năng nộp lần đầu."),
	/** details: {@code currentStatus}. */
	INVALID_VERIFICATION_STATE(HttpStatus.CONFLICT, "Trạng thái hồ sơ đã thay đổi. Vui lòng tải lại hồ sơ."),
	/** details: {@code applicantStatus}. */
	APPLICANT_SUSPENDED(HttpStatus.CONFLICT, "Tài khoản người nộp đang bị tạm khoá. Chỉ phê duyệt sau khi mở khoá."),
	CERTIFICATE_PURGED(HttpStatus.CONFLICT, "Hồ sơ đã hết hạn lưu giữ minh chứng. Người dùng cần nộp hồ sơ mới."),
	/** details: {@code consentVersion}. */
	CONSENT_REQUIRED(HttpStatus.CONFLICT, "Vui lòng đồng ý lại điều khoản hiển thị hồ sơ hiện hành.");

	private final HttpStatus status;
	private final String defaultMessage;

	VerificationErrorCode(HttpStatus status, String defaultMessage) {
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
