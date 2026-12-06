package com.mediq.moderation.internal;

import java.time.Clock;

import com.mediq.content.ContentModerationService;
import com.mediq.moderation.AdminDashboardService;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.dto.DashboardResponse;
import com.mediq.moderation.dto.DashboardResponse.AccountRoleCounts;
import com.mediq.moderation.dto.DashboardResponse.AccountStatusGroups;
import com.mediq.moderation.dto.DashboardResponse.DashboardShortcuts;
import com.mediq.moderation.dto.DashboardResponse.ReportStatusCounts;
import com.mediq.moderation.entity.Report.Status;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountDashboardCounts;
import com.mediq.verification.VerificationStatsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link AdminDashboardService} aggregating real-time KPIs across modules.
 */
@Service
public class AdminDashboardServiceImpl implements AdminDashboardService {

	private final UserAccountService userAccountService;
	private final ContentModerationService contentModerationService;
	private final VerificationStatsService verificationStatsService;
	private final ReportRepository reportRepository;
	private final Clock clock;

	/** Creates the dashboard service with read-only domain collaborators. */
	public AdminDashboardServiceImpl(UserAccountService userAccountService,
			ContentModerationService contentModerationService, VerificationStatsService verificationStatsService,
			ReportRepository reportRepository, Clock clock) {
		this.userAccountService = userAccountService;
		this.contentModerationService = contentModerationService;
		this.verificationStatsService = verificationStatsService;
		this.reportRepository = reportRepository;
		this.clock = clock;
	}

	/** Aggregates current KPIs in a single read-only transaction without recording an audit log. */
	@Override
	@Transactional(readOnly = true)
	public DashboardResponse getDashboard() {
		AccountDashboardCounts accountCounts = userAccountService.countAccountsForDashboard();
		AccountStatusGroups accounts = new AccountStatusGroups(
				AccountRoleCounts.of(accountCounts.activeNormalUsers(), accountCounts.activeVerifiedDoctors()),
				AccountRoleCounts.of(accountCounts.suspendedNormalUsers(), accountCounts.suspendedVerifiedDoctors()));

		return new DashboardResponse(clock.instant(), accounts, contentModerationService.countActiveQuestions(),
				contentModerationService.countActiveArticles(), verificationStatsService.countPendingVerifications(),
				new ReportStatusCounts(reportRepository.countByStatus(Status.PENDING),
						reportRepository.countByStatus(Status.REVIEWING)),
				DashboardShortcuts.DEFAULT);
	}

}
