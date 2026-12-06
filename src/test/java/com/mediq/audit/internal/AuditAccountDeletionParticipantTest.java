package com.mediq.audit.internal;

import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AuditAccountDeletionParticipantTest {

	@Mock
	private AuditLogService auditLogService;

	@InjectMocks
	private AuditAccountDeletionParticipant participant;

	@Test
	void recordsOneSelfDeletionWithTheAccountAsActorAndTargetAndNothingElse() {
		UUID accountId = UUID.randomUUID();

		participant.onAccountDeleting(accountId, Instant.parse("2026-12-06T08:00:00Z"));

		verify(auditLogService).record(accountId, "ACCOUNT_SELF_DELETED", "ACCOUNT", accountId);
	}

}
