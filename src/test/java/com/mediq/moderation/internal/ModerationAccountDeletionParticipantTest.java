package com.mediq.moderation.internal;

import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.UUID;

import com.mediq.moderation.ReportRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ModerationAccountDeletionParticipantTest {

	@Mock
	private ReportRepository reportRepository;

	@InjectMocks
	private ModerationAccountDeletionParticipant participant;

	@Test
	void resolvesOpenReportsAgainstTheDeletedAccountWithTheFixedNote() {
		UUID accountId = UUID.randomUUID();
		Instant now = Instant.parse("2026-12-06T08:00:00Z");

		participant.onAccountDeleting(accountId, now);

		verify(reportRepository).resolveOpenAgainstAccount(accountId, "Account đã bị xoá", now);
	}

}
