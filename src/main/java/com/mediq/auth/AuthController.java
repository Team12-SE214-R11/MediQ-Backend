package com.mediq.auth;

import java.util.UUID;

import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.LoginOutcome;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.dto.ChangePasswordRequest;
import com.mediq.auth.dto.ForgotPasswordRequest;
import com.mediq.auth.dto.LoginRequest;
import com.mediq.auth.dto.PasskeyChallengeOptions;
import com.mediq.auth.dto.PasskeyChallengeRequest;
import com.mediq.auth.dto.PasskeyListResponse;
import com.mediq.auth.dto.PasskeyLoginRequest;
import com.mediq.auth.dto.PasskeySummary;
import com.mediq.auth.dto.RegisterPasskeyRequest;
import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.RenamePasskeyRequest;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

	/** Registers a new patient/user account and triggers verification email delivery (API-AUTH-01, UC-AUTH-001). */
	@PostMapping("/register")
	public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE).body(authService.register(request));
	}

	/** Confirms email ownership using a 24-hour single-use verification token (API-AUTH-02, UC-AUTH-002.1). */
	@PostMapping("/verify-email")
	public ResponseEntity<MessageResponse> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.verifyEmail(request));
	}

	/** Re-issues an email verification link with anti-enumeration and rate limiting (API-AUTH-03, UC-AUTH-002.2). */
	@PostMapping("/resend-verification")
	public ResponseEntity<MessageResponse> resendVerification(
			@Valid @RequestBody ResendVerificationRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.resendVerification(request));
	}

	/** Authenticates email/password and returns either a full session cookie or a 2FA challenge (API-AUTH-04, UC-AUTH-003). */
	@PostMapping("/login")
	public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
		LoginOutcome outcome = authService.login(request, clientMetadata(httpRequest));
		return switch (outcome) {
			case LoginOutcome.Authenticated authenticated -> sessionResponse(authenticated.session());
			case LoginOutcome.TwoFactorRequired twoFactorRequired ->
				ResponseEntity.ok().cacheControl(NO_STORE).body(twoFactorRequired.challenge());
		};
	}

	/** Completes a pending 2FA sign-in using the 5-minute challenge token and 6-digit TOTP code (API-AUTH-10, UC-AUTH-007.2). */
	@PostMapping("/2fa/verify")
	public ResponseEntity<SessionResponse> verifyTwoFactor(@Valid @RequestBody VerifyTwoFactorRequest request,
			HttpServletRequest httpRequest) {
		return sessionResponse(authService.verifyTwoFactor(request, clientMetadata(httpRequest)));
	}

	/** Initiates TOTP setup or toggles 2FA on the authenticated account (API-AUTH-09, UC-AUTH-007.1). */
	@PutMapping("/2fa")
	public ResponseEntity<TwoFactorResponse> manageTwoFactor(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody TwoFactorRequest request) {
		return ResponseEntity.ok()
			.cacheControl(NO_STORE)
			.body(authService.manageTwoFactor(UUID.fromString(jwt.getSubject()), request));
	}

	/** Rotates the HttpOnly Refresh Token cookie and returns a fresh Access Token (API-AUTH-06, UC-AUTH-005). */
	@PostMapping("/refresh")
	public ResponseEntity<SessionResponse> refresh(
			@CookieValue(name = RefreshCookieFactory.COOKIE_NAME, required = false) String refreshToken,
			HttpServletRequest httpRequest) {
		SessionTokenPair session = authService.refresh(refreshToken, clientMetadata(httpRequest));
		return sessionResponse(session);
	}

	/** Revokes the current session's Refresh Token and clears the {@code refreshToken} cookie (API-AUTH-05, UC-AUTH-004). */
	@PostMapping("/logout")
	public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt,
			@CookieValue(name = RefreshCookieFactory.COOKIE_NAME, required = false) String refreshToken) {
		authService.logout(UUID.fromString(jwt.getSubject()), refreshToken);
		return ResponseEntity.noContent()
			.cacheControl(NO_STORE)
			.header(HttpHeaders.SET_COOKIE, refreshCookieFactory.clear().toString())
			.build();
	}

	/** Sends a 10-minute password recovery email for eligible active accounts without leaking existence (API-AUTH-07, UC-AUTH-006). */
	@PostMapping("/forgot-password")
	public ResponseEntity<MessageResponse> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.forgotPassword(request));
	}

	/** Resets the password via email token, clears login lockout, and revokes all Refresh Tokens (API-AUTH-08, UC-AUTH-006). */
	@PostMapping("/reset-password")
	public ResponseEntity<MessageResponse> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.resetPassword(request));
	}

	/** Changes password while signed in and revokes other session families without logging out the caller (API-AUTH-17, UC-AUTH-012). */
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

	/** Issues a 5-minute WebAuthn challenge for login (Guest) or Passkey registration (Bearer) (API-AUTH-12). */
	@PostMapping("/passkey/challenge")
	public ResponseEntity<PasskeyChallengeOptions> createPasskeyChallenge(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody PasskeyChallengeRequest request) {
		UUID accountId = jwt != null ? UUID.fromString(jwt.getSubject()) : null;
		return ResponseEntity.ok()
			.cacheControl(NO_STORE)
			.body(authService.createPasskeyChallenge(request.purpose(), accountId));
	}

	/** Verifies WebAuthn attestation and registers a Passkey on the authenticated account (API-AUTH-13, UC-AUTH-008.1). */
	@PostMapping("/passkey/register")
	public ResponseEntity<PasskeySummary> registerPasskey(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody RegisterPasskeyRequest request) {
		PasskeySummary summary = authService.registerPasskey(UUID.fromString(jwt.getSubject()), request);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(NO_STORE).body(summary);
	}

	/** Verifies a WebAuthn assertion and issues an Access Token + Refresh Token cookie (API-AUTH-11, UC-AUTH-008.2). */
	@PostMapping("/passkey/login")
	public ResponseEntity<SessionResponse> loginWithPasskey(@Valid @RequestBody PasskeyLoginRequest request,
			HttpServletRequest httpRequest) {
		return sessionResponse(authService.loginWithPasskey(request, clientMetadata(httpRequest)));
	}

	/** Lists Passkeys owned by the signed-in user without exposing raw keys (API-AUTH-14, UC-AUTH-011.1). */
	@GetMapping("/passkeys")
	public ResponseEntity<PasskeyListResponse> listPasskeys(@AuthenticationPrincipal Jwt jwt) {
		return ResponseEntity.ok().cacheControl(NO_STORE).body(authService.listPasskeys(UUID.fromString(jwt.getSubject())));
	}

	/** Renames a Passkey owned by the signed-in user (API-AUTH-15, UC-AUTH-011.2). */
	@PatchMapping("/passkeys/{id}")
	public ResponseEntity<PasskeySummary> renamePasskey(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody RenamePasskeyRequest request) {
		return ResponseEntity.ok()
			.cacheControl(NO_STORE)
			.body(authService.renamePasskey(UUID.fromString(jwt.getSubject()), id, request));
	}

	/** Permanently deletes a Passkey owned by the signed-in user without closing sessions (API-AUTH-16, UC-AUTH-011.3). */
	@DeleteMapping("/passkeys/{id}")
	public ResponseEntity<Void> deletePasskey(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		authService.deletePasskey(UUID.fromString(jwt.getSubject()), id);
		return ResponseEntity.noContent().cacheControl(NO_STORE).build();
	}

	/** Builds a 200 {@link SessionResponse} carrying the Refresh Token exclusively in an HttpOnly cookie. */
	private ResponseEntity<SessionResponse> sessionResponse(SessionTokenPair session) {
		return ResponseEntity.ok()
			.cacheControl(NO_STORE)
			.header(HttpHeaders.SET_COOKIE, refreshCookieFactory.create(session.refreshToken()).toString())
			.body(session.response());
	}

	/** Extracts client IP and User-Agent metadata stored only on persisted session rows. */
	private static ClientMetadata clientMetadata(HttpServletRequest request) {
		return new ClientMetadata(request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
	}

}
