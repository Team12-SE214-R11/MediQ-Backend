package com.mediq.user.internal;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.mediq.audit.AuditActorLookup;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountRepository.ActorUsernameProjection;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves non-deleted actor usernames from PostgreSQL for {@code audit_logs} projections (BR-29).
 */
@Component
public class AuditActorLookupImpl implements AuditActorLookup {

	private final AccountRepository accountRepository;

	/** Creates an actor username lookup backed by {@link AccountRepository}. */
	public AuditActorLookupImpl(AccountRepository accountRepository) {
		this.accountRepository = accountRepository;
	}

	/** Returns {@code accountId -> username} for active/suspended accounts, omitting {@code DELETED} accounts. */
	@Override
	@Transactional(readOnly = true)
	public Map<UUID, String> findActiveUsernamesByIds(Collection<UUID> actorIds) {
		if (actorIds == null || actorIds.isEmpty()) {
			return Map.of();
		}
		return accountRepository.findActiveUsernamesByIds(actorIds)
			.stream()
			.collect(Collectors.toMap(ActorUsernameProjection::getId, ActorUsernameProjection::getUsername));
	}

}
