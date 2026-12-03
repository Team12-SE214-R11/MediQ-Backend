package com.mediq.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.mediq.auth.AuthErrorCode;
import com.mediq.moderation.ModerationErrorCode;
import com.mediq.user.UserErrorCode;
import com.mediq.verification.VerificationErrorCode;
import org.junit.jupiter.api.Test;

/** Pins the error catalog to SRS 3.1.4.4 and the OpenAPI contract. */
class ErrorCodeCatalogTest {

	private static final Map<String, Integer> CONTRACT = contract(
			"400 MALFORMED_REQUEST CHALLENGE_INVALID PASSKEY_REGISTRATION_FAILED RESET_TOKEN_EXPIRED "
					+ "RESET_TOKEN_INVALID VERIFICATION_TOKEN_EXPIRED VERIFICATION_TOKEN_INVALID",
			"401 UNAUTHENTICATED TOKEN_INVALID TOKEN_EXPIRED TOKEN_REVOKED CHALLENGE_EXPIRED INVALID_CREDENTIALS "
					+ "PASSKEY_AUTH_FAILED TOTP_INVALID",
			"403 ROLE_NOT_ALLOWED NOT_OWNER FORBIDDEN ACCOUNT_SUSPENDED CANNOT_SUSPEND_SELF EMAIL_NOT_VERIFIED "
					+ "INVALID_PASSWORD SELF_REPORT_NOT_ALLOWED",
			"404 NOT_FOUND",
			"409 ACCOUNT_ALREADY_SUSPENDED ACCOUNT_NOT_SUSPENDED APPLICANT_SUSPENDED CERTIFICATE_PURGED "
					+ "CONSENT_REQUIRED EMAIL_ALREADY_EXISTS EMAIL_ALREADY_VERIFIED INVALID_REPORT_STATE "
					+ "INVALID_VERIFICATION_STATE PASSKEY_LIMIT_REACHED REPORT_ALREADY_EXISTS "
					+ "RESUBMISSION_NOT_ALLOWED TAG_ALREADY_EXISTS USERNAME_ALREADY_EXISTS "
					+ "VERIFICATION_ALREADY_PENDING VERIFICATION_ALREADY_SUBMITTED",
			"422 VALIDATION_FAILED",
			"423 ACCOUNT_LOCKED",
			"429 TOO_MANY_REQUESTS",
			"500 INTERNAL_ERROR");

	private static Map<String, Integer> contract(String... lines) {
		Map<String, Integer> result = new TreeMap<>();
		for (String line : lines) {
			String[] parts = line.split(" ");
			Arrays.stream(parts).skip(1).forEach(code -> result.put(code, Integer.valueOf(parts[0])));
		}
		return result;
	}

	private static List<ErrorCode> allCodes() {
		return Stream
			.<ErrorCode[]>of(CommonErrorCode.values(), AuthErrorCode.values(), UserErrorCode.values(),
					VerificationErrorCode.values(), ModerationErrorCode.values())
			.flatMap(Arrays::stream)
			.toList();
	}

	@Test
	void codesAreUniqueAcrossModules() {
		assertThat(allCodes()).extracting(ErrorCode::code).doesNotHaveDuplicates();
	}

	@Test
	void codesAndStatusesMatchTheContract() {
		Map<String, Integer> actual = allCodes().stream()
			.collect(Collectors.toMap(ErrorCode::code, code -> code.status().value(), (a, b) -> a, TreeMap::new));

		assertThat(actual).isEqualTo(CONTRACT);
	}

	@Test
	void everyCodeHasAUserMessage() {
		assertThat(allCodes()).allSatisfy(code -> assertThat(code.defaultMessage()).isNotBlank());
		assertThat(FieldErrorCode.values()).allSatisfy(code -> assertThat(code.defaultMessage()).isNotBlank());
	}

	/** CONTRIBUTING: a new code is documented in ERROR_CODES.md in the same change. */
	@Test
	void everyCodeIsDocumented() throws IOException {
		String document = Files.readString(Path.of("ERROR_CODES.md"));

		assertThat(allCodes()).allSatisfy(code -> assertThat(document)
			.containsPattern("\\|\\s*" + code.code() + "\\s*\\|\\s*" + code.status().value() + "\\s*\\|"));
		assertThat(FieldErrorCode.values())
			.allSatisfy(code -> assertThat(document).containsPattern("\\|\\s*" + code.name() + "\\s*\\|"));
	}

	@Test
	void fieldCodesMatchTheContract() {
		assertThat(FieldErrorCode.values()).extracting(Enum::name)
			.containsExactlyInAnyOrder("REQUIRED", "BLANK", "MAX_LENGTH_EXCEEDED", "MIN_LENGTH_NOT_REACHED",
					"INVALID_FORMAT", "OUT_OF_RANGE", "TOO_MANY_ITEMS", "TOO_MANY_PENDING_IMAGES", "INVALID_IMAGE_ID",
					"INVALID_TAG_ID", "FILE_TOO_LARGE", "UNSUPPORTED_FILE_TYPE", "PASSWORD_POLICY_VIOLATION",
					"PASSWORD_UNCHANGED");
	}

}
