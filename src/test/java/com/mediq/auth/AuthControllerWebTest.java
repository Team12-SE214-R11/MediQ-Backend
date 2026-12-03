package com.mediq.auth;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.MessageResponse;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.AccountStatus;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@Import(SecurityConfig.class)
class AuthControllerWebTest {

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AuthService authService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@Test
	void registerReturns201NoStoreAndTrimsInputs() throws Exception {
		UUID id = UUID.randomUUID();
		when(authService.register(any(RegisterRequest.class))).thenReturn(new RegisterResponse(id, Role.NORMAL_USER,
				AccountStatus.ACTIVE, false, "Đăng ký thành công. Vui lòng kiểm tra email để xác minh tài khoản."));

		mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{
				  "email": "  duy@example.com  ",
				  "username": "  duy_nguyen  ",
				  "displayName": "  Nguyễn Duy  ",
				  "password": "MediQ2026!"
				}
				"""))
			.andExpect(status().isCreated())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.id").value(id.toString()))
			.andExpect(jsonPath("$.role").value("NORMAL_USER"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.emailVerified").value(false));

		verify(authService).register(new RegisterRequest("duy@example.com", "duy_nguyen", "Nguyễn Duy", "MediQ2026!"));
	}

	@Test
	void registerRejectsInvalidFieldsWith422AndNeverCallsService() throws Exception {
		mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{
				  "email": "   ",
				  "username": "duy nguyen!",
				  "displayName": "Duy<script>",
				  "password": "weak"
				}
				"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[?(@.field=='email')].code", hasItem("BLANK")))
			.andExpect(jsonPath("$.errors[?(@.field=='username')].code", hasItem("INVALID_FORMAT")))
			.andExpect(jsonPath("$.errors[?(@.field=='displayName')].code", hasItem("INVALID_FORMAT")))
			.andExpect(jsonPath("$.errors[?(@.field=='password')].code", hasItem("PASSWORD_POLICY_VIOLATION")));

		verifyNoInteractions(authService);
	}

	@Test
	void verifyEmailReturns200MessageResponseAndNoStoreHeader() throws Exception {
		when(authService.verifyEmail(any())).thenReturn(new MessageResponse("Email đã được xác minh. Bạn có thể đăng nhập."));

		mvc.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "  sample-token-123  " }
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.message").value("Email đã được xác minh. Bạn có thể đăng nhập."));
	}

	@Test
	void resendVerificationIncludesRetryAfterHeaderOn429() throws Exception {
		when(authService.resendVerification(any())).thenThrow(
				AppException.withDetails(CommonErrorCode.TOO_MANY_REQUESTS, Map.of("retryAfterSeconds", 48L)));

		mvc.perform(post("/api/v1/auth/resend-verification").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "duy@example.com" }
				"""))
			.andExpect(status().isTooManyRequests())
			.andExpect(header().string(HttpHeaders.RETRY_AFTER, "48"))
			.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
			.andExpect(jsonPath("$.details.retryAfterSeconds").value(48));
	}

}
