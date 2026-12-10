package com.mediq.user.dto;

import java.util.UUID;

/** Public author details for content and social responses. */
public record AuthorSummary(UUID id, String username, String displayName, String avatarUrl, boolean verifiedDoctor) {
}
