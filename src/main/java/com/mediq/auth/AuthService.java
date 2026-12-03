package com.mediq.auth;

import com.mediq.auth.dto.RegisterRequest;
import com.mediq.auth.dto.RegisterResponse;
import com.mediq.auth.dto.ResendVerificationRequest;
import com.mediq.auth.dto.VerifyEmailRequest;
import com.mediq.common.api.MessageResponse;

/** Authentication and account verification operations (FR-01, REQ-AUTH-001, REQ-AUTH-002). */
public interface AuthService {

	RegisterResponse register(RegisterRequest request);

	MessageResponse verifyEmail(VerifyEmailRequest request);

	MessageResponse resendVerification(ResendVerificationRequest request);

}
