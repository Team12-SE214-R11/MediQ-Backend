package com.mediq.user;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.api.ImageInfo;
import com.mediq.user.dto.AdminProfile;
import com.mediq.user.dto.AuthorSummary;
import com.mediq.user.dto.PublicProfile;

/** Profile reads and edits of members (REQ-USR-001..003). */
public interface UserProfileService {

	/** API-ADM-18: the signed-in ADMIN's own profile; 404 when the account is missing, deleted or not an ADMIN. */
	AdminProfile getAdminProfile(UUID accountId);

	/** API-USR-01: the caller's own profile. */
	PublicProfile getOwnProfile(UUID accountId);

	/**
	 * API-USR-02: changes the display name and, when {@code bio} is not null, the bio (an empty string clears it).
	 * Inputs are already trimmed and validated.
	 */
	PublicProfile updateOwnProfile(UUID accountId, String displayName, String bio);

	/** API-USR-03: public profile of another member; 404 for a missing, deleted or ADMIN account. */
	PublicProfile getPublicProfile(UUID userId);

	/** Public authors, including the anonymized account retained for content by deleted members. */
	Map<UUID, AuthorSummary> getAuthorSummaries(Collection<UUID> accountIds);

	default AuthorSummary getAuthorSummary(UUID accountId) {
		return getAuthorSummaries(List.of(accountId)).get(accountId);
	}

	/**
	 * API-USR-04: validates the image, stores its three variants and switches the account to it, then purges the
	 * previous avatar. A failed validation keeps the old avatar.
	 */
	ImageInfo updateAvatar(UUID accountId, byte[] content);

	/**
	 * API-USR-05: removes the avatar and purges every variant. Idempotent: an account without an avatar is not an
	 * error. Other profile fields are untouched.
	 */
	void deleteAvatar(UUID accountId);

}
