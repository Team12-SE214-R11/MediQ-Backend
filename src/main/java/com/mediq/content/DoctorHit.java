package com.mediq.content;

import java.util.UUID;

/** A Doctor Profile found by search; the public identity (name, avatar, badge) comes from {@code AuthorLookup}. */
public record DoctorHit(UUID accountId, String specialty, String professionalTitle, String workplace,
		double relevance) {
}
