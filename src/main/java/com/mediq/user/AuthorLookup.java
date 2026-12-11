package com.mediq.user;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;

/**
 * Read-only view of accounts as authors, for modules above {@code user} (content, verification, social). It keeps
 * {@code Account} and its repository inside this module (code_conventions 1).
 */
public interface AuthorLookup {

	/**
	 * Loads the public summary of every given account in one query. Ids without an account are absent from the map;
	 * a soft-deleted account is returned with the neutral deleted name and no badge (BR-26).
	 */
	Map<UUID, AuthorSummary> findAuthors(Collection<UUID> accountIds);

}
