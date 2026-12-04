package com.mediq.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Response payload for {@code PUT /api/v1/auth/2fa} matching the OpenAPI {@code oneOf} variants. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TwoFactorResponse(TwoFactorAction action, boolean twoFactorEnabled, String secret, String otpauthUri,
		String message) {
}
