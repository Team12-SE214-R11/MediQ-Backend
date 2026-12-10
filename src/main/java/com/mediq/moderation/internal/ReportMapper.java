package com.mediq.moderation.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.content.ContentModerationService;
import com.mediq.content.ContentModerationService.ImageOwnerType;
import com.mediq.content.ContentModerationService.RootContentView;
import com.mediq.content.ContentModerationService.RootKind;
import com.mediq.moderation.dto.AdminAccountDetail;
import com.mediq.moderation.dto.AuthorSummary;
import com.mediq.moderation.dto.ReportDetail;
import com.mediq.moderation.dto.ReportHistoryEntry;
import com.mediq.moderation.dto.ReportSummary;
import com.mediq.moderation.dto.ReportTargetDetail;
import com.mediq.moderation.dto.ReportTransitionResponse;
import com.mediq.moderation.entity.Report;
import com.mediq.moderation.entity.Report.Status;
import com.mediq.moderation.entity.Report.TargetType;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.social.CommentModerationService;
import com.mediq.social.CommentModerationService.CommentRootType;
import com.mediq.social.CommentModerationService.CommentView;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AdminAccountDetailView;
import com.mediq.user.UserAccountService.AuthorSummaryView;
import org.springframework.stereotype.Component;

/**
 * Helper mapping {@link Report} entities, cross-module target projections, and audit history into moderation DTOs.
 */
@Component
class ReportMapper {

	static final String TARGET_TYPE_REPORT = "REPORT";
	static final String ACTION_REVIEW_STARTED = "REPORT_REVIEW_STARTED";
	static final String ACTION_RESOLVED = "REPORT_RESOLVED";
	static final String ACTION_REJECTED = "REPORT_REJECTED";
	static final String ACTION_REOPENED = "REPORT_REOPENED";
	private static final int EXCERPT_MAX_LENGTH = 160;

	private final UserAccountService userAccountService;
	private final ContentModerationService contentModerationService;
	private final CommentModerationService commentModerationService;
	private final AuditLogService auditLogService;

	ReportMapper(UserAccountService userAccountService, ContentModerationService contentModerationService,
			CommentModerationService commentModerationService, AuditLogService auditLogService) {
		this.userAccountService = userAccountService;
		this.contentModerationService = contentModerationService;
		this.commentModerationService = commentModerationService;
		this.auditLogService = auditLogService;
	}

	/** Batch-loads reporters and target previews for a page of reports. */
	TargetBatchContext loadBatchContext(List<Report> reports) {
		Set<UUID> reporterIds = new HashSet<>();
		Set<UUID> questionIds = new HashSet<>();
		Set<UUID> articleIds = new HashSet<>();
		Set<UUID> commentIds = new HashSet<>();
		Set<UUID> accountTargetIds = new HashSet<>();

		for (Report report : reports) {
			reporterIds.add(report.getReporterId());
			switch (report.getTargetType()) {
				case QUESTION -> questionIds.add(report.getTargetId());
				case ARTICLE -> articleIds.add(report.getTargetId());
				case COMMENT -> commentIds.add(report.getTargetId());
				case ACCOUNT -> accountTargetIds.add(report.getTargetId());
			}
		}

		Map<UUID, CommentView> comments = commentModerationService.findComments(commentIds);
		for (CommentView comment : comments.values()) {
			if (comment.rootType() == CommentRootType.QUESTION) {
				questionIds.add(comment.rootId());
			}
			else {
				articleIds.add(comment.rootId());
			}
		}

		Map<UUID, RootContentView> questions = contentModerationService.findRootContents(RootKind.QUESTION,
				questionIds);
		Map<UUID, RootContentView> articles = contentModerationService.findRootContents(RootKind.ARTICLE, articleIds);
		Set<UUID> accountIds = new HashSet<>(reporterIds);
		accountIds.addAll(accountTargetIds);
		Map<UUID, AuthorSummaryView> authors = userAccountService.findAuthorSummariesByIds(accountIds);

		return new TargetBatchContext(authors, questions, articles, comments);
	}

	/** Maps a {@link Report} row into a queue summary using preloaded batch context. */
	ReportSummary toSummary(Report report, TargetBatchContext batch) {
		AuthorSummary reporter = toAuthorSummary(batch.authors().get(report.getReporterId()), report.getReporterId());
		String excerpt = computeQueueExcerpt(report, batch);
		return new ReportSummary(report.getId(), report.getTargetType(), report.getTargetId(), excerpt,
				report.getReason(), reporter, report.getCreatedAt(), report.getStatus());
	}

	/** Maps a {@link Report} row into full administrative detail with reconstructed history and target snapshot. */
	ReportDetail toDetail(Report report) {
		Map<UUID, AuthorSummaryView> authors = new LinkedHashMap<>(
				userAccountService.findAuthorSummariesByIds(List.of(report.getReporterId())));
		AuthorSummary reporter = toAuthorSummary(authors.get(report.getReporterId()), report.getReporterId());

		ReportTargetDetail targetDetail = loadTargetDetail(report.getTargetType(), report.getTargetId());
		String excerpt = extractExcerpt(report.getTargetType(), targetDetail);
		Instant updatedAt = report.getUpdatedAt() != null ? report.getUpdatedAt() : report.getCreatedAt();
		List<ReportHistoryEntry> history = buildHistory(report);

		return new ReportDetail(report.getId(), report.getTargetType(), report.getTargetId(), excerpt,
				report.getReason(), reporter, report.getCreatedAt(), report.getStatus(), updatedAt, history,
				targetDetail);
	}

	/** Maps a state transition result into {@link ReportTransitionResponse}. */
	static ReportTransitionResponse toTransitionResponse(Report report, Instant fallbackNow) {
		Instant updatedAt = report.getUpdatedAt() != null ? report.getUpdatedAt() : fallbackNow;
		return new ReportTransitionResponse(report.getId(), report.getStatus(), updatedAt);
	}

	/** Converts a {@link CommentRootType} to {@link RootKind}. */
	static RootKind toRootKind(CommentRootType rootType) {
		return rootType == CommentRootType.QUESTION ? RootKind.QUESTION : RootKind.ARTICLE;
	}

	/** Converts a report {@link TargetType} to {@link ImageOwnerType}. */
	static ImageOwnerType toImageOwnerType(TargetType targetType) {
		return switch (targetType) {
			case QUESTION -> ImageOwnerType.QUESTION;
			case ARTICLE -> ImageOwnerType.ARTICLE;
			case COMMENT -> ImageOwnerType.COMMENT;
			case ACCOUNT -> throw new IllegalArgumentException("Account reports have no content images");
		};
	}

	/** Converts a report {@link TargetType} to {@link NotificationRelatedType}. */
	static NotificationRelatedType toRelatedType(TargetType targetType) {
		return switch (targetType) {
			case QUESTION -> NotificationRelatedType.QUESTION;
			case ARTICLE -> NotificationRelatedType.ARTICLE;
			case COMMENT -> NotificationRelatedType.COMMENT;
			case ACCOUNT -> NotificationRelatedType.ACCOUNT;
		};
	}

	private String computeQueueExcerpt(Report report, TargetBatchContext batch) {
		return switch (report.getTargetType()) {
			case QUESTION -> Optional.ofNullable(batch.questions().get(report.getTargetId()))
				.filter(RootContentView::active)
				.map(q -> truncateExcerpt(q.title()))
				.orElse(null);
			case ARTICLE -> Optional.ofNullable(batch.articles().get(report.getTargetId()))
				.filter(RootContentView::active)
				.map(a -> truncateExcerpt(a.title()))
				.orElse(null);
			case COMMENT -> {
				CommentView comment = batch.comments().get(report.getTargetId());
				if (comment == null || !comment.active()) {
					yield null;
				}
				RootContentView root = comment.rootType() == CommentRootType.QUESTION
						? batch.questions().get(comment.rootId()) : batch.articles().get(comment.rootId());
				yield (root != null && root.active()) ? truncateExcerpt(comment.content()) : null;
			}
			case ACCOUNT -> userAccountService.findAdminAccountDetail(report.getTargetId())
				.map(AdminAccountDetailView::displayName)
				.orElse(null);
		};
	}

	private ReportTargetDetail loadTargetDetail(TargetType targetType, UUID targetId) {
		return switch (targetType) {
			case ACCOUNT -> userAccountService.findAdminAccountDetail(targetId)
				.map(account -> ReportTargetDetail.ofAccount(new AdminAccountDetail(account.id(),
						account.displayName(), account.username(), account.role(), account.status(), account.email(),
						account.createdAt(), account.suspendedUntil(), account.suspensionReason())))
				.orElseGet(() -> ReportTargetDetail.deleted(targetId, TargetType.ACCOUNT));
			case QUESTION -> loadRootTargetDetail(RootKind.QUESTION, TargetType.QUESTION, targetId);
			case ARTICLE -> loadRootTargetDetail(RootKind.ARTICLE, TargetType.ARTICLE, targetId);
			case COMMENT -> {
				Optional<CommentView> maybeComment = commentModerationService.findComment(targetId);
				if (maybeComment.isEmpty() || !maybeComment.get().active()) {
					yield ReportTargetDetail.deleted(targetId, TargetType.COMMENT);
				}
				CommentView comment = maybeComment.get();
				boolean rootActive = contentModerationService
					.findRootContent(toRootKind(comment.rootType()), comment.rootId())
					.map(RootContentView::active)
					.orElse(false);
				if (!rootActive) {
					yield ReportTargetDetail.deleted(targetId, TargetType.COMMENT);
				}
				AuthorSummaryView author = userAccountService.findAuthorSummariesByIds(List.of(comment.authorId()))
					.get(comment.authorId());
				yield ReportTargetDetail.ofComment(comment.id(), comment.content(),
						toAuthorSummary(author, comment.authorId()), comment.rootType().name(), comment.rootId());
			}
		};
	}

	private ReportTargetDetail loadRootTargetDetail(RootKind kind, TargetType targetType, UUID targetId) {
		Optional<RootContentView> maybeContent = contentModerationService.findRootContent(kind, targetId);
		if (maybeContent.isEmpty() || !maybeContent.get().active()) {
			return ReportTargetDetail.deleted(targetId, targetType);
		}
		RootContentView content = maybeContent.get();
		AuthorSummaryView author = userAccountService.findAuthorSummariesByIds(List.of(content.authorId()))
			.get(content.authorId());
		return ReportTargetDetail.ofRootContent(content.id(), targetType, content.title(), content.body(),
				toAuthorSummary(author, content.authorId()));
	}

	private List<ReportHistoryEntry> buildHistory(Report report) {
		List<ReportHistoryEntry> history = new ArrayList<>();
		history.add(new ReportHistoryEntry(Status.PENDING, report.getCreatedAt(), report.getReporterId()));
		for (AuditLogSummary audit : auditLogService.findTargetHistory(TARGET_TYPE_REPORT, report.getId())) {
			Status mapped = mapAuditToStatus(audit);
			if (mapped != null) {
				history.add(new ReportHistoryEntry(mapped, audit.createdAt(), audit.actorId()));
			}
		}
		return history;
	}

	private static Status mapAuditToStatus(AuditLogSummary audit) {
		Object toStatus = audit.metadata() == null ? null : audit.metadata().get("toStatus");
		if (toStatus instanceof String raw) {
			try {
				return Status.valueOf(raw);
			}
			catch (IllegalArgumentException ignored) {
				// Fall back to action mapping below.
			}
		}
		return switch (audit.action()) {
			case ACTION_REVIEW_STARTED, ACTION_REOPENED -> Status.REVIEWING;
			case ACTION_REJECTED -> Status.REJECTED;
			case ACTION_RESOLVED -> Status.RESOLVED;
			default -> null;
		};
	}

	private static String extractExcerpt(TargetType targetType, ReportTargetDetail detail) {
		if ("DELETED".equals(detail.status())) {
			return null;
		}
		return switch (targetType) {
			case QUESTION, ARTICLE -> truncateExcerpt(detail.title());
			case COMMENT -> truncateExcerpt(detail.body());
			case ACCOUNT -> detail.account() != null ? detail.account().displayName() : null;
		};
	}

	private static String truncateExcerpt(String text) {
		if (text == null || text.length() <= EXCERPT_MAX_LENGTH) {
			return text;
		}
		return text.substring(0, EXCERPT_MAX_LENGTH);
	}

	private static AuthorSummary toAuthorSummary(AuthorSummaryView view, UUID fallbackId) {
		if (view == null) {
			return new AuthorSummary(fallbackId, "deleted_user", "Deleted MediQ user", null, false);
		}
		return new AuthorSummary(view.id(), view.username(), view.displayName(), view.avatarUrl(),
				view.verifiedDoctor());
	}

	record TargetBatchContext(Map<UUID, AuthorSummaryView> authors, Map<UUID, RootContentView> questions,
			Map<UUID, RootContentView> articles, Map<UUID, CommentView> comments) {
	}

}
