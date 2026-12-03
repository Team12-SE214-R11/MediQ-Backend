package com.mediq.auth.dto;

import com.mediq.security.Role;

/** Authenticated session payload returned after login or token refresh (API-AUTH-04, API-AUTH-06). */
public record SessionResponse(String accessToken, String tokenType, long expiresIn, Role role) {
}
