package com.mediq.user;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * Searches accounts for {@code GET /search}. {@code user} owns {@code accounts}, so {@code content} asks through this
 * interface (same pattern as {@link AuthorLookup}).
 */
public interface UserSearchLookup {

	/**
	 * Accounts that are not an Admin and not deleted, whose name or username contains {@code q} ignoring case and
	 * diacritics, or whose name resembles it (a typo). A suspended account is listed with {@code suspended} true; a
	 * doctor who hid their profile (BR-32) is not listed. Best match first, then newest.
	 *
	 * @param likeText {@code q} with LIKE wildcards escaped by {@code !}
	 * @param excludeDoctors leave out the doctors the DOCTORS category already lists (visible profile, ACTIVE account),
	 *        so that {@code category=ALL}
	 *        does not show one person twice
	 */
	Page<UserHit> searchUsers(String q, String likeText, boolean excludeDoctors, Pageable pageable);

}
