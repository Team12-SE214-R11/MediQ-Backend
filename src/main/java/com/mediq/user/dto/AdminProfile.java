package com.mediq.user.dto;

import java.util.UUID;

/** Minimal view of the signed-in ADMIN (OpenAPI {@code AdminProfile}). Never carries the email or any secret. */
public record AdminProfile(UUID id, String username, String displayName) {
}
