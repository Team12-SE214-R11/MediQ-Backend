package com.mediq.auth.dto;

import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.user.AccountStatus;

/** Response body for {@code POST /api/v1/auth/register} (API-AUTH-01, OpenAPI 201 Created). */
public record RegisterResponse(UUID id, Role role, AccountStatus status, boolean emailVerified, String message) {
}
