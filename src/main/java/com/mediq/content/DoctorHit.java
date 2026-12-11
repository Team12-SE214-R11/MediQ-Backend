package com.mediq.content;

import java.time.Instant;
import java.util.UUID;

/**
 * A Doctor Profile found by search; the public identity (name, avatar, badge) comes from {@code AuthorLookup}.
 * {@code createdAt} is when the profile was created.
 */
public record DoctorHit(UUID accountId, String specialty, String professionalTitle, String workplace,
		double relevance, Instant createdAt) {
}
