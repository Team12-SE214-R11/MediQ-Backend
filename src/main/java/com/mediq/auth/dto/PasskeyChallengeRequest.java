package com.mediq.auth.dto;

import jakarta.validation.constraints.NotNull;

/** Request payload for {@code POST /api/v1/auth/passkey/challenge} (API-AUTH-12). */
public record PasskeyChallengeRequest(@NotNull PasskeyChallengePurpose purpose) {
}
