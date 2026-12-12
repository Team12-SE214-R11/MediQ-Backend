package com.mediq.content;

import java.util.UUID;

/**
 * How many articles an author still has on the platform. {@code content} owns {@code articles}; the Doctor Profile
 * ({@code verification}) asks through this interface and never reads the table.
 */
public interface AuthorArticleCountLookup {

	/** Articles of the author that are not deleted (BR-11); a counter is never stored (API-DV-11). */
	long countActiveArticles(UUID authorId);

}
