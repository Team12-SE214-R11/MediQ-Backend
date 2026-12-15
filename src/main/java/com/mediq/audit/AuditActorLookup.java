package com.mediq.audit;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Port implemented by the {@code user} module to resolve active actor usernames for {@code audit_logs} projections
 * without violating one-way module dependencies.
 */
public interface AuditActorLookup {

	/**
	 * Resolves usernames for non-deleted accounts matching {@code actorIds}.
	 * Deleted accounts are omitted so callers project {@code actorUsername = null} per BR-29.
	 *
	 * @param actorIds collection of actor account UUIDs
	 * @return map of {@code accountId -> username} for non-deleted accounts
	 */
	Map<UUID, String> findActiveUsernamesByIds(Collection<UUID> actorIds);

}
