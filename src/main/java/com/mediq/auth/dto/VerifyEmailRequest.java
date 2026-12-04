package com.mediq.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Request payload for {@code POST /api/v1/auth/verify-email} (API-AUTH-02, UC-AUTH-002.1). */
public record VerifyEmailRequest(@NotBlank String token) {
}
