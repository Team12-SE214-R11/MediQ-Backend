package com.mediq.content.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mediq.common.api.AuthorSummary;

/**
 * One result of {@code GET /search} (API-SOC-22). The schema is flat and closed ({@code additionalProperties:
 * false}), and a field that does not apply to the kind of result is sent as {@code null}, never left out:
 * <ul>
 * <li>QUESTION and ARTICLE: {@code title}, {@code excerpt}, {@code author}, {@code tags}, {@code createdAt}.</li>
 * <li>DOCTOR ({@code id} is the account id): {@code username}, {@code displayName}, {@code avatarUrl},
 * {@code verifiedDoctor}, {@code suspended}, {@code specialty}, {@code createdAt}.</li>
 * <li>USER ({@code id} is the account id): {@code username}, {@code displayName}, {@code avatarUrl},
 * {@code verifiedDoctor}, {@code suspended}, {@code createdAt}; {@code specialty} is null.</li>
 * <li>TAG: {@code tagName}, {@code createdAt}.</li>
 * </ul>
 */
@JsonInclude(value = JsonInclude.Include.ALWAYS, content = JsonInclude.Include.ALWAYS)
public record SearchHit(ResultType resultType, UUID id, double relevanceScore, String title, String excerpt,
		AuthorSummary author, List<TagSummary> tags, String username, String displayName, String avatarUrl,
		Boolean verifiedDoctor, Boolean suspended, String specialty, String tagName, Instant createdAt) {

	public enum ResultType {
		QUESTION,
		ARTICLE,
		DOCTOR,
		USER,
		TAG
	}

	/** A question or an article. */
	public static SearchHit content(ResultType type, UUID id, double relevanceScore, String title, String excerpt,
			AuthorSummary author, List<TagSummary> tags, Instant createdAt) {
		return new SearchHit(type, id, relevanceScore, title, excerpt, author, tags, null, null, null, null, null,
				null, null, createdAt);
	}

	/**
	 * A doctor. Only ACTIVE accounts are searched, so {@code suspended} is false; {@code author} may be null when the
	 * account could not be loaded, and then the identity fields are null too.
	 */
	public static SearchHit doctor(UUID accountId, double relevanceScore, AuthorSummary author, String specialty,
			Instant createdAt) {
		return new SearchHit(ResultType.DOCTOR, accountId, relevanceScore, null, null, null, null,
				author == null ? null : author.username(), author == null ? null : author.displayName(),
				author == null ? null : author.avatarUrl(), author == null ? null : author.verifiedDoctor(), false,
				specialty, null, createdAt);
	}

	/**
	 * A user other than an Admin. Unlike a doctor, a suspended account is listed, with {@code suspended} true.
	 * {@code author} may be null when the account could not be loaded, and then the identity fields are null too.
	 */
	public static SearchHit user(UUID accountId, double relevanceScore, AuthorSummary author, boolean suspended,
			Instant createdAt) {
		return new SearchHit(ResultType.USER, accountId, relevanceScore, null, null, null, null,
				author == null ? null : author.username(), author == null ? null : author.displayName(),
				author == null ? null : author.avatarUrl(), author == null ? null : author.verifiedDoctor(), suspended,
				null, null, createdAt);
	}

	/** A specialty tag. */
	public static SearchHit tag(UUID tagId, double relevanceScore, String name, Instant createdAt) {
		return new SearchHit(ResultType.TAG, tagId, relevanceScore, null, null, null, null, null, null, null, null,
				null, null, name, createdAt);
	}

}
