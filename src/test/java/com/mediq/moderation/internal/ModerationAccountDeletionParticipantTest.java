package com.mediq.moderation.internal;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.entity.Report;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.ReportsResolvedByDeletion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class ModerationAccountDeletionParticipantTest {

	@Mock
	private ReportRepository reportRepository;

	@Mock
	private ApplicationEventPublisher events;

	@InjectMocks
	private ModerationAccountDeletionParticipant participant;

	@Test
	void resolvesOpenReportsAgainstTheDeletedAccountWithTheFixedNote(@Mock Report report) {
		UUID accountId = UUID.randomUUID();
		Instant now = Instant.parse("2026-12-06T08:00:00Z");
		when(report.getId()).thenReturn(UUID.randomUUID());
		when(report.getReporterId()).thenReturn(UUID.randomUUID());
		when(reportRepository.lockOpenAgainstTarget(Report.TargetType.ACCOUNT, accountId)).thenReturn(List.of(report));

		participant.onAccountDeleting(accountId, now);

		verify(reportRepository).resolveOpenAgainstAccount(accountId, "Account đã bị xoá", now);
		verify(events).publishEvent(new ReportsResolvedByDeletion(NotificationRelatedType.ACCOUNT, accountId, accountId,
				List.of(new ReportsResolvedByDeletion.ResolvedReport(report.getId(), report.getReporterId()))));
	}

}
