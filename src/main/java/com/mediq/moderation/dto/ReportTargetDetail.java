package com.mediq.moderation.dto;

import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.moderation.entity.Report;

/**
 * Polymorphic target payload embedded in {@link ReportDetail} matching OpenAPI {@code ReportTargetDetail}.
 * Deleted targets redact all text, author, root context, and account profile fields to {@code null}.
 */
public record ReportTargetDetail(UUID id, Report.TargetType targetType, String status, String title, String body,
		AuthorSummary author, String rootType, UUID rootId, AdminAccountDetail account) {

	/** Target payload when the reported content, root, or account has been deleted. */
	public static ReportTargetDetail deleted(UUID id, Report.TargetType targetType) {
		return new ReportTargetDetail(id, targetType, "DELETED", null, null, null, null, null, null);
	}

	/** Target payload for a non-deleted reported account. */
	public static ReportTargetDetail ofAccount(AdminAccountDetail account) {
		return new ReportTargetDetail(account.id(), Report.TargetType.ACCOUNT, account.status().name(), null, null, null,
				null, null, account);
	}

	/** Target payload for an {@code ACTIVE} reported question or article. */
	public static ReportTargetDetail ofRootContent(UUID id, Report.TargetType targetType, String title, String body,
			AuthorSummary author) {
		return new ReportTargetDetail(id, targetType, "ACTIVE", title, body, author, null, null, null);
	}

	/** Target payload for an {@code ACTIVE} reported comment belonging to an {@code ACTIVE} root. */
	public static ReportTargetDetail ofComment(UUID id, String body, AuthorSummary author, String rootType,
			UUID rootId) {
		return new ReportTargetDetail(id, Report.TargetType.COMMENT, "ACTIVE", null, body, author, rootType, rootId,
				null);
	}

}
