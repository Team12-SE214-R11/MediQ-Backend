package com.mediq.common.api;

/**
 * Body of the few endpoints whose contract explicitly returns {@code MessageResponse} (OpenAPI {@code auth.yaml}:
 * {@code POST /auth/verify-email}, {@code POST /auth/resend-verification}, {@code POST /auth/forgot-password},
 * {@code POST /auth/reset-password}).
 *
 * <p>Do <strong>not</strong> use this record as a generic wrapper or return type in other modules: use {@code 204 No Content}
 * for actions with no payload (deletes, logout, change password), each endpoint's domain DTO for operations with data,
 * and {@link ErrorResponse} via {@link AppException} for errors (SRS 3.1.4.4).
 */
public record MessageResponse(String message) {
}
