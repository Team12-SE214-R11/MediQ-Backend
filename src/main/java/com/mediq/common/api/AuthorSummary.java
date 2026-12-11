package com.mediq.common.api;

import java.util.UUID;

/**
 * Public identity of a content author or reviewer (OpenAPI {@code AuthorSummary}). {@code verifiedDoctor} is derived at
 * read time (BR-05); a deleted account is shown with the neutral name set by account deletion (BR-26).
 */
public record AuthorSummary(UUID id, String username, String displayName, String avatarUrl, boolean verifiedDoctor) {
}
