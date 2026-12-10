package com.mediq.verification.dto;

import jakarta.validation.constraints.NotNull;

/** Body of {@code PUT /doctors/me/visibility}: {@code hidden = true} takes the profile off public pages (BR-32). */
public record VisibilityRequest(@NotNull Boolean hidden) {
}
