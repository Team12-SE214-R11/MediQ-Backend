package com.mediq.user;

import java.time.Instant;
import java.util.UUID;

/**
 * Hook through which a module cleans up the data it owns when a member deletes their account (API-USR-06, BR-25 to
 * BR-29). {@code user} cannot depend on the modules above it, so each of them implements this interface and the
 * account-deletion service calls every implementation <b>inside the same transaction</b>: an exception from any
 * participant rolls the whole deletion back (NFR-06).
 *
 * <p>Implementations still to be written by their modules: {@code auth} (done), {@code verification} (cancel PENDING
 * verification, erase licence data and Doctor Profile, BR-28), {@code social} (delete Bookmarks and Notifications,
 * detach Votes from the account, BR-27), {@code content} (purge PENDING images), {@code moderation} (resolve open
 * Reports against the account) and {@code audit} (write the audit record with internal ids only, BR-29).
 */
public interface AccountDeletionParticipant {

	/** Called after the account row has been anonymised; {@code accountId} is the deleted account. */
	void onAccountDeleting(UUID accountId, Instant now);

}
