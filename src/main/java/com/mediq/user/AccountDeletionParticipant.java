package com.mediq.user;

import java.time.Instant;
import java.util.UUID;

/**
 * Hook through which a module cleans up the data it owns when a member deletes their account (API-USR-06, BR-25 to
 * BR-29). {@code user} cannot depend on the modules above it, so each of them implements this interface and the
 * account-deletion service calls every implementation <b>inside the same transaction</b>: an exception from any
 * participant rolls the whole deletion back (NFR-06).
 *
 * <p>Implementations: {@code auth} (revoke sign-in data), {@code moderation} (resolve open Reports against the
 * account) and {@code audit} (write the audit record with internal ids only, BR-29). The database trigger
 * {@code fn_accounts_cleanup_doctor_data} covers {@code verification} (cancel PENDING verification, erase licence data
 * and Doctor Profile, BR-28) and {@code fn_accounts_cleanup_content_social} covers {@code social} and {@code content}
 * (delete Bookmarks and Notifications, detach Votes, orphan PENDING images, BR-27).
 */
public interface AccountDeletionParticipant {

	/** Called after the account row has been anonymised; {@code accountId} is the deleted account. */
	void onAccountDeleting(UUID accountId, Instant now);

}
