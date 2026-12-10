package com.mediq.verification.dto;

import java.time.Instant;

/** Current visibility of the caller's Doctor Profile. */
public record VisibilityResponse(boolean hidden, Instant updatedAt) {
}
