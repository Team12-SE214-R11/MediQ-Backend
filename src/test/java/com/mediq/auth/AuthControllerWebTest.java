package com.mediq.auth;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.LoginOutcome;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.PasskeyChallengeOptions;
import com.mediq.auth.dto.PasskeyChallengePurpose;
import com.mediq.auth.dto.PasskeyListResponse;
import com.mediq.auth.dto.PasskeyLoginRequest;
import com.mediq.auth.dto.PasskeySummary;
import com.mediq.auth.dto.PendingTwoFactorResponse;
import com.mediq.auth.dto.RegisterPasskeyRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.RenamePasskeyRequest;
import com.mediq.auth.dto.ResetPasswordRequest;
import com.mediq.auth.dto.SessionResponse;
import com.mediq.auth.dto.TwoFactorAction;
import com.mediq.auth.dto.TwoFactorRequest;
import com.mediq.auth.dto.TwoFactorResponse;
import com.mediq.auth.dto.VerifyTwoFactorRequest;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.MessageResponse;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.AccountStatus;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class AuthControllerWebTest {

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AuthService authService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@BeforeEach
	void stubActiveAccountLookup() {
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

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

	@Test
	void loginReturnsSessionJsonAndHttpOnlyRefreshCookieWithoutBodyRefreshToken() throws Exception {
		when(authService.login(any(LoginRequest.class), any(ClientMetadata.class)))
			.thenReturn(new LoginOutcome.Authenticated(new SessionTokenPair(
					new SessionResponse("access-token-jwt", "Bearer", 900L, Role.NORMAL_USER), "refresh-token-jwt")));

		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "  duy@example.com ", "password": "MediQ2026!" }
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=refresh-token-jwt")))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Strict")))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Path=/api/v1/auth")))
			.andExpect(jsonPath("$.accessToken").value("access-token-jwt"))
			.andExpect(jsonPath("$.tokenType").value("Bearer"))
			.andExpect(jsonPath("$.expiresIn").value(900))
			.andExpect(jsonPath("$.role").value("NORMAL_USER"))
			.andExpect(jsonPath("$.refreshToken").doesNotExist());

		verify(authService).login(eq(new LoginRequest("duy@example.com", "MediQ2026!")), any(ClientMetadata.class));
	}

	@Test
	void loginWithTwoFactorReturnsChallengeWithoutCookieAndVerifyTwoFactorIssuesSessionCookie() throws Exception {
		when(authService.login(any(LoginRequest.class), any(ClientMetadata.class)))
			.thenReturn(new LoginOutcome.TwoFactorRequired(new PendingTwoFactorResponse(true, "challenge-123", 300L)));

		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "admin@mediq.health", "password": "MediQ2026!" }
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.requiresTwoFactor").value(true))
			.andExpect(jsonPath("$.challengeToken").value("challenge-123"))
			.andExpect(jsonPath("$.expiresIn").value(300));

		mvc.perform(post("/api/v1/auth/2fa/verify").contentType(MediaType.APPLICATION_JSON).content("""
				{ "challengeToken": "challenge-123", "totpCode": "12345" }
				"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[?(@.field=='totpCode')].code", hasItem("INVALID_FORMAT")));

		when(authService.verifyTwoFactor(eq(new VerifyTwoFactorRequest("challenge-123", "012345")),
				any(ClientMetadata.class)))
			.thenReturn(new SessionTokenPair(new SessionResponse("admin-at", "Bearer", 900L, Role.ADMIN), "admin-rt"));

		mvc.perform(post("/api/v1/auth/2fa/verify").contentType(MediaType.APPLICATION_JSON).content("""
				{ "challengeToken": "  challenge-123 ", "totpCode": "012345" }
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=admin-rt")))
			.andExpect(jsonPath("$.accessToken").value("admin-at"))
			.andExpect(jsonPath("$.role").value("ADMIN"));
	}

	@Test
	void manageTwoFactorRequiresAuthAndOmitsNullFieldsPerOpenApiVariant() throws Exception {
		mvc.perform(put("/api/v1/auth/2fa").contentType(MediaType.APPLICATION_JSON).content("""
				{ "action": "SETUP" }
				"""))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		UUID userId = UUID.randomUUID();
		when(authService.manageTwoFactor(userId, new TwoFactorRequest(TwoFactorAction.SETUP, null, null)))
			.thenReturn(new TwoFactorResponse(TwoFactorAction.SETUP, false, "JBSWY3DPEHPK3PXP",
					"otpauth://totp/MediQ:u1?secret=JBSWY3DPEHPK3PXP", null));

		mvc.perform(put("/api/v1/auth/2fa").with(accessJwt(userId, "NORMAL_USER"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "action": "SETUP" }
					"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.action").value("SETUP"))
			.andExpect(jsonPath("$.twoFactorEnabled").value(false))
			.andExpect(jsonPath("$.secret").value("JBSWY3DPEHPK3PXP"))
			.andExpect(jsonPath("$.otpauthUri").exists())
			.andExpect(jsonPath("$.message").doesNotExist());
	}

	@Test
	void refreshRequiresAllowedOriginAndRotatesCookie() throws Exception {
		mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("refreshToken", "old-rt")))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		verifyNoInteractions(authService);

		when(authService.refresh(eq("old-rt"), any(ClientMetadata.class))).thenReturn(new SessionTokenPair(
				new SessionResponse("rotated-at", "Bearer", 900L, Role.VERIFIED_DOCTOR), "rotated-rt"));

		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, "http://localhost:5173")
			.cookie(new Cookie("refreshToken", "old-rt")))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=rotated-rt")))
			.andExpect(jsonPath("$.accessToken").value("rotated-at"))
			.andExpect(jsonPath("$.role").value("VERIFIED_DOCTOR"));
	}

	@Test
	void logoutRequiresAuthAndOriginThenReturns204AndClearsCookie() throws Exception {
		mvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.ORIGIN, "http://localhost:5173"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		UUID accountId = UUID.randomUUID();
		mvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.ORIGIN, "http://localhost:5173")
			.cookie(new Cookie("refreshToken", "session-rt"))
			.with(accessJwt(accountId, "NORMAL_USER")))
			.andExpect(status().isNoContent())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

		verify(authService).logout(accountId, "session-rt");
	}

	@Test
	void forgotPasswordAndResetPasswordValidateAndReturnNoStoreMessages() throws Exception {
		when(authService.forgotPassword(any())).thenReturn(new MessageResponse(
				"Nếu email đã đăng ký và đủ điều kiện, liên kết đặt lại mật khẩu đã được gửi. Vui lòng kiểm tra hộp thư."));

		mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "email": "  duy@example.com  " }
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.message").isNotEmpty());
		verify(authService).forgotPassword(new ForgotPasswordRequest("duy@example.com"));

		mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "valid-token", "newPassword": "weak" }
				"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[?(@.field=='newPassword')].code", hasItem("PASSWORD_POLICY_VIOLATION")));

		when(authService.resetPassword(any())).thenReturn(
				new MessageResponse("Đã đặt lại mật khẩu. Vui lòng đăng nhập bằng mật khẩu mới."));
		mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "token": "  reset-token  ", "newPassword": "MediQ2026!New" }
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
		verify(authService).resetPassword(new ResetPasswordRequest("reset-token", "MediQ2026!New"));
	}

	@Test
	void changePasswordTooManyWrongPasswordsIs429WithRetryAfter() throws Exception {
		UUID userId = UUID.randomUUID();
		doThrow(AppException.withDetails(CommonErrorCode.TOO_MANY_REQUESTS, Map.of("retryAfterSeconds", 540L)))
			.when(authService)
			.changePassword(eq(userId), eq("current-rt"), any());

		mvc.perform(put("/api/v1/auth/password").header(HttpHeaders.ORIGIN, "http://localhost:5173")
			.cookie(new Cookie("refreshToken", "current-rt"))
			.with(accessJwt(userId, "NORMAL_USER"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "currentPassword": "MediQ2026!", "newPassword": "MediQ2026!New" }
					"""))
			.andExpect(status().isTooManyRequests())
			.andExpect(header().string(HttpHeaders.RETRY_AFTER, "540"))
			.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
			.andExpect(jsonPath("$.details.retryAfterSeconds").value(540));
	}

	@Test
	void changePasswordRequiresOriginRejectsAdminAndPreservesCurrentCookie() throws Exception {
		UUID adminId = UUID.randomUUID();
		mvc.perform(put("/api/v1/auth/password").contentType(MediaType.APPLICATION_JSON).content("""
				{ "currentPassword": "MediQ2026!", "newPassword": "MediQ2026!New" }
				"""))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));

		mvc.perform(put("/api/v1/auth/password").header(HttpHeaders.ORIGIN, "http://localhost:5173")
			.with(accessJwt(adminId, "ADMIN"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "currentPassword": "MediQ2026!", "newPassword": "MediQ2026!New" }
					"""))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		verifyNoInteractions(authService);

		UUID userId = UUID.randomUUID();
		mvc.perform(put("/api/v1/auth/password").header(HttpHeaders.ORIGIN, "http://localhost:5173")
			.cookie(new Cookie("refreshToken", "current-rt"))
			.with(accessJwt(userId, "NORMAL_USER"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "currentPassword": "MediQ2026!", "newPassword": "MediQ2026!New" }
					"""))
			.andExpect(status().isNoContent())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

		verify(authService).changePassword(userId, "current-rt",
				new ChangePasswordRequest("MediQ2026!", "MediQ2026!New"));
	}

	@Test
	void passkeyChallengeRegisterLoginAndManagementEndpointsMatchOpenApiContracts() throws Exception {
		when(authService.createPasskeyChallenge(PasskeyChallengePurpose.LOGIN, null))
			.thenReturn(new PasskeyChallengeOptions.LoginOptionsResponse(PasskeyChallengePurpose.LOGIN,
					new PasskeyChallengeOptions.LoginPublicKeyOptions("c29tZS1yYW5kb20tMzItYnl0ZS1jaGFsbGVuZ2UtMDA",
							"localhost", 300000L, "required")));

		mvc.perform(post("/api/v1/auth/passkey/challenge").contentType(MediaType.APPLICATION_JSON).content("""
				{ "purpose": "LOGIN" }
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.purpose").value("LOGIN"))
			.andExpect(jsonPath("$.publicKey.rpId").value("localhost"));

		String overlongId = "a".repeat(256);
		mvc.perform(post("/api/v1/auth/passkey/login").contentType(MediaType.APPLICATION_JSON).content("""
				{
				  "challenge": "c29tZS1yYW5kb20tMzItYnl0ZS1jaGFsbGVuZ2UtMDA",
				  "credential": {
				    "id": "%s",
				    "rawId": "%s",
				    "type": "public-key",
				    "response": {
				      "clientDataJSON": "abc",
				      "authenticatorData": "def",
				      "signature": "ghi"
				    }
				  }
				}
				""".formatted(overlongId, overlongId)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[?(@.field=='credential.id')].code", hasItem("MAX_LENGTH_EXCEEDED")));

		when(authService.loginWithPasskey(any(PasskeyLoginRequest.class), any(ClientMetadata.class)))
			.thenReturn(new SessionTokenPair(new SessionResponse("pk-at", "Bearer", 900L, Role.NORMAL_USER), "pk-rt"));

		mvc.perform(post("/api/v1/auth/passkey/login").contentType(MediaType.APPLICATION_JSON).content("""
				{
				  "challenge": "c29tZS1yYW5kb20tMzItYnl0ZS1jaGFsbGVuZ2UtMDA",
				  "credential": {
				    "id": "Y3JlZGVudGlhbC1pZA",
				    "rawId": "Y3JlZGVudGlhbC1pZA",
				    "type": "public-key",
				    "response": {
				      "clientDataJSON": "abc",
				      "authenticatorData": "def",
				      "signature": "ghi"
				    }
				  }
				}
				"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=pk-rt")))
			.andExpect(jsonPath("$.accessToken").value("pk-at"));

		UUID userId = UUID.randomUUID();
		UUID passkeyId = UUID.randomUUID();
		Instant createdAt = Instant.parse("2026-12-03T10:00:00Z");

		when(authService.registerPasskey(eq(userId), any(RegisterPasskeyRequest.class)))
			.thenReturn(new PasskeySummary(passkeyId, "MacBook", createdAt, null));
		mvc.perform(post("/api/v1/auth/passkey/register").with(accessJwt(userId, "NORMAL_USER"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{
					  "challenge": "c29tZS1yYW5kb20tMzItYnl0ZS1jaGFsbGVuZ2UtMDA",
					  "credential": {
					    "id": "Y3JlZGVudGlhbC1pZA",
					    "rawId": "Y3JlZGVudGlhbC1pZA",
					    "type": "public-key",
					    "response": {
					      "clientDataJSON": "abc",
					      "attestationObject": "def",
					      "transports": ["internal"]
					    }
					  },
					  "name": "MacBook"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(passkeyId.toString()))
			.andExpect(jsonPath("$.name").value("MacBook"));

		when(authService.listPasskeys(userId))
			.thenReturn(new PasskeyListResponse(List.of(new PasskeySummary(passkeyId, "MacBook", createdAt, null))));
		mvc.perform(get("/api/v1/auth/passkeys").with(accessJwt(userId, "NORMAL_USER")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data[0].id").value(passkeyId.toString()));

		mvc.perform(patch("/api/v1/auth/passkeys/not-a-uuid").with(accessJwt(userId, "NORMAL_USER"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "name": "Phone" }
					"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[?(@.field=='id')].code", hasItem("INVALID_FORMAT")));

		when(authService.renamePasskey(userId, passkeyId, new RenamePasskeyRequest("Phone")))
			.thenReturn(new PasskeySummary(passkeyId, "Phone", createdAt, null));
		mvc.perform(patch("/api/v1/auth/passkeys/" + passkeyId).with(accessJwt(userId, "NORMAL_USER"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "name": "  Phone  " }
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("Phone"));

		mvc.perform(delete("/api/v1/auth/passkeys/" + passkeyId).with(accessJwt(userId, "NORMAL_USER")))
			.andExpect(status().isNoContent())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
		verify(authService).deletePasskey(userId, passkeyId);
	}

	private static JwtRequestPostProcessor accessJwt(UUID accountId, String role) {
		return jwt().jwt(j -> j.subject(accountId.toString())
			.jti(UUID.randomUUID().toString())
			.issuedAt(Instant.now())
			.claim(JwtTokenProvider.CLAIM_ROLE, role)
			.claim(JwtTokenProvider.CLAIM_STATUS, "ACTIVE")
			.claim(JwtTokenProvider.CLAIM_TOKEN_TYPE, JwtTokenProvider.TOKEN_TYPE_ACCESS));
	}

}
