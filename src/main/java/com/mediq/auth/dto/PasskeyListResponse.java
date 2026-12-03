package com.mediq.auth.dto;

import java.util.List;

/** Wrapper response for {@code GET /api/v1/auth/passkeys} (API-AUTH-14, UC-AUTH-011.1). */
public record PasskeyListResponse(List<PasskeySummary> data) {
}
