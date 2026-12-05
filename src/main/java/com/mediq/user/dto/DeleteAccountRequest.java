package com.mediq.user.dto;

import jakarta.validation.constraints.NotBlank;

/** Body of {@code DELETE /api/v1/users/me} (API-USR-06). Missing is REQUIRED, empty is BLANK (both 422). */
public record DeleteAccountRequest(@NotBlank String password) {
}
