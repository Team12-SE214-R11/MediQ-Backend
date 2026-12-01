package com.mediq.common.api;

/**
 * Per-field codes used in {@code errors[].code} of a 422 response (SRS 3.1.4.4).
 *
 * <p>Declaration order matters: when one field breaks several rules, the constant declared first is reported.
 */
public enum FieldErrorCode {

	REQUIRED("Trường này là bắt buộc."),
	BLANK("Trường này không được để trống."),
	MAX_LENGTH_EXCEEDED("Vượt quá độ dài tối đa cho phép."),
	MIN_LENGTH_NOT_REACHED("Chưa đủ độ dài tối thiểu."),
	INVALID_FORMAT("Giá trị không đúng định dạng."),
	OUT_OF_RANGE("Giá trị nằm ngoài khoảng cho phép."),
	TOO_MANY_ITEMS("Vượt quá số lượng cho phép."),
	TOO_MANY_PENDING_IMAGES("Bạn đã đạt giới hạn 20 ảnh chờ gắn vào nội dung. Vui lòng đăng nội dung hoặc thử lại sau."),
	INVALID_IMAGE_ID("Ảnh không tồn tại hoặc không dùng được. Vui lòng tải ảnh lên lại."),
	INVALID_TAG_ID("Thẻ không tồn tại hoặc đã bị xoá. Vui lòng chọn thẻ khác."),
	FILE_TOO_LARGE("Mỗi tệp tối đa 10 Megabytes."),
	UNSUPPORTED_FILE_TYPE("Chỉ chấp nhận ảnh JPEG, PNG, WEBP hoặc GIF tĩnh."),
	/** Single code for every password rule (NFR-04.2). */
	PASSWORD_POLICY_VIOLATION(
			"Mật khẩu phải có 8–64 ký tự, gồm chữ thường, chữ hoa, chữ số và ký tự đặc biệt hợp lệ."),
	PASSWORD_UNCHANGED("Mật khẩu mới phải khác mật khẩu hiện tại.");

	private final String defaultMessage;

	FieldErrorCode(String defaultMessage) {
		this.defaultMessage = defaultMessage;
	}

	public String defaultMessage() {
		return defaultMessage;
	}

}
