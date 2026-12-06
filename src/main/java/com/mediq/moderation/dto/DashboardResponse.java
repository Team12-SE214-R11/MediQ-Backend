package com.mediq.moderation.dto;

import java.time.Instant;

/**
 * Snapshot KPI response for {@code GET /api/v1/admin/dashboard} (API-ADM-16, UC-ADM-014).
 * Excludes {@code ADMIN} and {@code DELETED} accounts from role counts.
 */
public record DashboardResponse(Instant generatedAt, AccountStatusGroups accounts, long activeQuestions,
		long activeArticles, long pendingVerifications, ReportStatusCounts reports, DashboardShortcuts shortcuts) {

	/** Active and suspended member counts grouped separately. */
	public record AccountStatusGroups(AccountRoleCounts active, AccountRoleCounts suspended) {
	}

	/** Non-admin member counts by role where {@code total = normalUsers + verifiedDoctors}. */
	public record AccountRoleCounts(long normalUsers, long verifiedDoctors, long total) {
		public static AccountRoleCounts of(long normalUsers, long verifiedDoctors) {
			return new AccountRoleCounts(normalUsers, verifiedDoctors, normalUsers + verifiedDoctors);
		}
	}

	/** Open report counts grouped by {@code PENDING} and {@code REVIEWING}. */
	public record ReportStatusCounts(long pending, long reviewing) {
	}

	/** Constant relative admin UI/API shortcut paths declared by OpenAPI. */
	public record DashboardShortcuts(String accounts, String verifications, String reports, String tags) {
		public static final DashboardShortcuts DEFAULT = new DashboardShortcuts("/admin/accounts",
				"/admin/verifications", "/admin/reports", "/admin/tags");
	}

}
