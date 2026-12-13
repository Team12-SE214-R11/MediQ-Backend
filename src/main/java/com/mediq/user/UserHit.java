package com.mediq.user;

import java.time.Instant;
import java.util.UUID;

/**
 * An account found by {@code GET /search?category=USERS}. The public identity (name, avatar, badge) comes from
 * {@link AuthorLookup}; {@code createdAt} is when the account was created.
 */
public record UserHit(UUID accountId, boolean suspended, double relevance, Instant createdAt) {
}
