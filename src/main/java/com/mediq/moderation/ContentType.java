package com.mediq.moderation;

/**
 * Content types eligible for admin cascade removal via {@code POST /api/v1/admin/content-removals} (API-ADM-09).
 */
public enum ContentType {
	QUESTION,
	ARTICLE,
	COMMENT
}
