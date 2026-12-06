package com.mediq.audit.internal;

import java.time.Instant;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.user.AccountDeletionParticipant;

import org.springframework.stereotype.Component;

/**
 * Writes the single audit record of a self-service account deletion (UC-USR-004 step 7, BR-23, BR-29). The account is
 * both actor and target and only its internal id is stored; the row survives because accounts are soft-deleted.
 */
@Component
class AuditAccountDeletionParticipant implements AccountDeletionParticipant {

	static final String ACTION = "ACCOUNT_SELF_DELETED";
	static final String TARGET_TYPE = "ACCOUNT";

	private final AuditLogService auditLogService;

	AuditAccountDeletionParticipant(AuditLogService auditLogService) {
		this.auditLogService = auditLogService;
	}

	@Override
	public void onAccountDeleting(UUID accountId, Instant now) {
		auditLogService.record(accountId, ACTION, TARGET_TYPE, accountId);
	}

}
