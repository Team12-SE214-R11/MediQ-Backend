package com.mediq.auth.dto;

/** Response returned by {@code POST /api/v1/auth/login} when 2FA verification is required (API-AUTH-04, SD-AUTH-02). */
public record PendingTwoFactorResponse(boolean requiresTwoFactor, String challengeToken, long expiresIn) {
}
