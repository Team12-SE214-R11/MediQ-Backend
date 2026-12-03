package com.mediq.auth;

import java.util.UUID;

import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.LoginOutcome;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.ResetPasswordRequest;
import com.mediq.auth.dto.SessionResponse;
import com.mediq.auth.dto.TwoFactorRequest;
import com.mediq.auth.dto.TwoFactorResponse;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.auth.dto.VerifyTwoFactorRequest;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.MessageResponse;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authentication and session endpoints under {@code /api/v1/auth}. */
@RestController
@RequestMapping("/auth")
public class AuthController {

	private static final CacheControl NO_STORE = CacheControl.noStore();

	private final AuthService authService;
	private final RefreshCookieFactory refreshCookieFactory;

	public AuthController(AuthService authService, RefreshCookieFactory refreshCookieFactory) {
		this.authService = authService;
		this.refreshCookieFactory = refreshCookieFactory;
	}

	@PostMapping("/register")
	public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE).body(authService.register(request));
	}

	@PostMapping("/verify-email")
	public ResponseEntity<MessageResponse> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.verifyEmail(request));
	}

	@PostMapping("/resend-verification")
	public ResponseEntity<MessageResponse> resendVerification(
			@Valid @RequestBody ResendVerificationRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.resendVerification(request));
	}

	@PostMapping("/login")
	public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
		LoginOutcome outcome = authService.login(request, clientMetadata(httpRequest));
		return switch (outcome) {
			case LoginOutcome.Authenticated authenticated -> sessionResponse(authenticated.session());
			case LoginOutcome.TwoFactorRequired twoFactorRequired ->
				ResponseEntity.ok().cacheControl(NO_STORE).body(twoFactorRequired.challenge());
		};
	}

	@PostMapping("/2fa/verify")
	public ResponseEntity<SessionResponse> verifyTwoFactor(@Valid @RequestBody VerifyTwoFactorRequest request,
			HttpServletRequest httpRequest) {
		return sessionResponse(authService.verifyTwoFactor(request, clientMetadata(httpRequest)));
	}

	@PutMapping("/2fa")
	public ResponseEntity<TwoFactorResponse> manageTwoFactor(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody TwoFactorRequest request) {
		return ResponseEntity.ok()
			.cacheControl(NO_STORE)
			.body(authService.manageTwoFactor(UUID.fromString(jwt.getSubject()), request));
	}

	@PostMapping("/refresh")
	public ResponseEntity<SessionResponse> refresh(
			@CookieValue(name = RefreshCookieFactory.COOKIE_NAME, required = false) String refreshToken,
			HttpServletRequest httpRequest) {
		SessionTokenPair session = authService.refresh(refreshToken, clientMetadata(httpRequest));
		return sessionResponse(session);
	}

	@PostMapping("/logout")
	public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt,
			@CookieValue(name = RefreshCookieFactory.COOKIE_NAME, required = false) String refreshToken) {
		authService.logout(UUID.fromString(jwt.getSubject()), refreshToken);
		return ResponseEntity.noContent()
			.cacheControl(NO_STORE)
			.header(HttpHeaders.SET_COOKIE, refreshCookieFactory.clear().toString())
			.build();
	}

	@PostMapping("/forgot-password")
	public ResponseEntity<MessageResponse> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.forgotPassword(request));
	}

	@PostMapping("/reset-password")
	public ResponseEntity<MessageResponse> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.resetPassword(request));
	}

	@PutMapping("/password")
	public ResponseEntity<Void> changePassword(@AuthenticationPrincipal Jwt jwt,
			@CookieValue(name = RefreshCookieFactory.COOKIE_NAME, required = false) String refreshToken,
			@Valid @RequestBody ChangePasswordRequest request) {
		// Password change is restricted to NORMAL_USER and VERIFIED_DOCTOR (UC-AUTH-012 E3, API-AUTH-17).
		if (Role.ADMIN.name().equals(jwt.getClaimAsString(JwtTokenProvider.CLAIM_ROLE))) {
			throw new AppException(CommonErrorCode.FORBIDDEN);
		}
		authService.changePassword(UUID.fromString(jwt.getSubject()), refreshToken, request);
		return ResponseEntity.noContent().cacheControl(NO_STORE).build();
	}

	private ResponseEntity<SessionResponse> sessionResponse(SessionTokenPair session) {
		return ResponseEntity.ok()
			.cacheControl(NO_STORE)
			.header(HttpHeaders.SET_COOKIE, refreshCookieFactory.create(session.refreshToken()).toString())
			.body(session.response());
	}

	private static ClientMetadata clientMetadata(HttpServletRequest request) {
		return new ClientMetadata(request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
	}

}
