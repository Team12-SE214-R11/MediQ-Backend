package com.mediq.auth;

import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.common.api.MessageResponse;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public authentication endpoints under {@code /api/v1/auth}. */
@RestController
@RequestMapping("/auth")
public class AuthController {

	private static final CacheControl NO_STORE = CacheControl.noStore();

	private final AuthService authService;

	public AuthController(AuthService authService) {
		this.authService = authService;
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

}
