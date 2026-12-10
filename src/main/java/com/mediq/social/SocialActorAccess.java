package com.mediq.social;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Acquires account locks before content locks in social write transactions. */
@Component
public class SocialActorAccess {

	private final UserAccountService accounts;

	public SocialActorAccess(UserAccountService accounts) {
		this.accounts = accounts;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void lockMember(UUID actorId) {
		var actor = accounts.lockActiveOrSuspendedById(actorId)
			.orElseThrow(() -> new AppException(CommonErrorCode.TOKEN_REVOKED));
		if (actor.status() != AccountStatus.ACTIVE) {
			throw new AppException(CommonErrorCode.TOKEN_REVOKED);
		}
		if (actor.role() == Role.ADMIN) {
			throw new AppException(CommonErrorCode.ROLE_NOT_ALLOWED);
		}
	}

	/** A deleted notification recipient does not block a comment. Lock remaining accounts in UUID order. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockMemberAndRecipient(UUID actorId, UUID recipientId) {
		lockMemberAndRecipients(actorId, List.of(recipientId));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void lockMemberAndRecipients(UUID actorId, Collection<UUID> recipientIds) {
		for (UUID accountId : Stream.concat(Stream.of(actorId), recipientIds.stream()).distinct().sorted().toList()) {
			if (actorId.equals(accountId)) {
				lockMember(actorId);
			}
			else {
				accounts.lockActiveOrSuspendedById(accountId);
			}
		}
	}

}
