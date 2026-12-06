package com.mediq.moderation.internal;

import java.time.Instant;
import java.util.UUID;

import com.mediq.moderation.ReportRepository;
import com.mediq.user.AccountDeletionParticipant;

import org.springframework.stereotype.Component;

/**
 * Resolves the open reports against an account when its owner deletes it (UC-USR-004 step 6, FR-14, BR-27). Reports
 * stay in the table; they only change from PENDING or REVIEWING to RESOLVED with a fixed note.
 */
@Component
class ModerationAccountDeletionParticipant implements AccountDeletionParticipant {

	static final String RESOLUTION_NOTE = "Account đã bị xoá";

	private final ReportRepository reportRepository;

	ModerationAccountDeletionParticipant(ReportRepository reportRepository) {
		this.reportRepository = reportRepository;
	}

	@Override
	public void onAccountDeleting(UUID accountId, Instant now) {
		reportRepository.resolveOpenAgainstAccount(accountId, RESOLUTION_NOTE, now);
	}

}
