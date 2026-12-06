package com.mediq.moderation.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.common.api.AppException;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ContentModerationService;
import com.mediq.content.ContentModerationService.RootContentView;
import com.mediq.content.ContentModerationService.RootKind;
import com.mediq.content.entity.Image;
import com.mediq.moderation.ModerationErrorCode;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.ReportService;
import com.mediq.moderation.dto.AdminAccountDetail;
import com.mediq.moderation.dto.AuthorSummary;
import com.mediq.moderation.dto.ReportCreated;
import com.mediq.moderation.dto.ReportDetail;
import com.mediq.moderation.dto.ReportHistoryEntry;
import com.mediq.moderation.dto.ReportSummary;
import com.mediq.moderation.dto.ReportTargetDetail;
import com.mediq.moderation.dto.ReportTransitionResponse;
import com.mediq.moderation.dto.ReportedImagesResponse;
import com.mediq.moderation.entity.Report;
import com.mediq.moderation.entity.Report.Status;
import com.mediq.moderation.entity.Report.TargetType;
import com.mediq.notification.NotificationService;
import com.mediq.notification.entity.Notification;
import com.mediq.security.Role;
import com.mediq.social.CommentModerationService;
import com.mediq.social.CommentModerationService.CommentView;
import com.mediq.social.entity.Comment;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AdminAccountDetailView;
import com.mediq.user.UserAccountService.AuthorSummaryView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link ReportService} managing report submission, queue/detail projections,
 * status transitions, audit history, and notifications (API-ADM-01..08, UC-ADM-001..007).
 */
@Service
public class ReportServiceImpl implements ReportService {

	private static final String TARGET_TYPE_REPORT = "REPORT";
	private static final String ACTION_REVIEW_STARTED = "REPORT_REVIEW_STARTED";
	private static final String ACTION_RESOLVED = "REPORT_RESOLVED";
	private static final String ACTION_REJECTED = "REPORT_REJECTED";
	private static final String ACTION_REOPENED = "REPORT_REOPENED";
	private static final int EXCERPT_MAX_LENGTH = 160;
	private static final List<Status> OPEN_STATUSES = List.of(Status.PENDING, Status.REVIEWING);

	private final ReportRepository reportRepository;
	private final UserAccountService userAccountService;
	private final ContentModerationService contentModerationService;
	private final CommentModerationService commentModerationService;
	private final AuditLogService auditLogService;
	private final NotificationService notificationService;
	private final Clock clock;

	/** Creates the report moderation service with domain, audit, and notification collaborators. */
	public ReportServiceImpl(ReportRepository reportRepository, UserAccountService userAccountService,
			ContentModerationService contentModerationService, CommentModerationService commentModerationService,
			AuditLogService auditLogService, NotificationService notificationService, Clock clock) {
		this.reportRepository = reportRepository;
		this.userAccountService = userAccountService;
		this.contentModerationService = contentModerationService;
		this.commentModerationService = commentModerationService;
		this.auditLogService = auditLogService;
		this.notificationService = notificationService;
		this.clock = clock;
	}

	/**
	 * Validates target existence/activeness, blocks self-reports and duplicate open reports, persists a {@code PENDING}
	 * report, and notifies the reporter (API-ADM-01, UC-ADM-001).
	 */
	@Override
	@Transactional
	public ReportCreated submitReport(UUID reporterId, TargetType targetType, UUID targetId, String reason) {
		UUID targetOwnerId = resolveActiveTargetOwnerForReport(targetType, targetId);
		if (reporterId.equals(targetOwnerId)) {
			throw new AppException(ModerationErrorCode.SELF_REPORT_NOT_ALLOWED);
		}
		if (reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatusIn(reporterId, targetType, targetId,
				OPEN_STATUSES)) {
			throw new AppException(ModerationErrorCode.REPORT_ALREADY_EXISTS);
		}

		Report saved;
		try {
			saved = reportRepository.saveAndFlush(new Report(reporterId, targetType, targetId, reason));
		}
		catch (DataIntegrityViolationException ex) {
			if (isDuplicateOpenReport(ex)) {
				throw new AppException(ModerationErrorCode.REPORT_ALREADY_EXISTS);
			}
			throw ex;
		}

		notificationService.send(reporterId, null, saved.getId(), Notification.Type.REPORT_CREATED,
				"Báo cáo đã được ghi nhận", "Báo cáo vi phạm của bạn đã được tiếp nhận và đang chờ xem xét.",
				toRelatedType(targetType), targetId);

		return new ReportCreated(saved.getId(), saved.getTargetType(), saved.getTargetId(), saved.getReason(),
				saved.getStatus(), saved.getCreatedAt());
	}

	/** Lists reports matching optional filters without mutating report status (API-ADM-02, UC-ADM-002). */
	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<ReportSummary> listReports(PageQuery query, Status status, TargetType targetType,
			UUID relatedUserId) {
		Page<Report> page = reportRepository.findQueue(status == null ? null : status.name(),
				targetType == null ? null : targetType.name(), relatedUserId,
				PageRequest.of(query.page() - 1, query.size()));

		List<Report> reports = page.getContent();
		TargetBatchContext batch = loadBatchContext(reports);
		return PaginationResponse.from(page, report -> toSummary(report, batch));
	}

	/** Loads full report details, reconstructed audit history, and target context (API-ADM-03, UC-ADM-002). */
	@Override
	@Transactional(readOnly = true)
	public ReportDetail getReportDetail(UUID reportId) {
		Report report = reportRepository.findById(reportId).orElseThrow(AppException::notFound);
		Map<UUID, AuthorSummaryView> authors = new java.util.LinkedHashMap<>(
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

	/** Lists {@code CONFIRMED} images attached to an active reported content item (API-ADM-08, UC-ADM-007). */
	@Override
	@Transactional(readOnly = true)
	public ReportedImagesResponse getReportedImages(UUID reportId) {
		Report report = reportRepository.findById(reportId).orElseThrow(AppException::notFound);
		return switch (report.getTargetType()) {
			case ACCOUNT -> new ReportedImagesResponse(List.of());
			case QUESTION -> {
				requireActiveRoot(RootKind.QUESTION, report.getTargetId());
				yield new ReportedImagesResponse(
						contentModerationService.findConfirmedImages(Image.OwnerType.QUESTION, report.getTargetId()));
			}
			case ARTICLE -> {
				requireActiveRoot(RootKind.ARTICLE, report.getTargetId());
				yield new ReportedImagesResponse(
						contentModerationService.findConfirmedImages(Image.OwnerType.ARTICLE, report.getTargetId()));
			}
			case COMMENT -> {
				CommentView comment = commentModerationService.findComment(report.getTargetId())
					.filter(CommentView::active)
					.orElseThrow(AppException::notFound);
				requireActiveRoot(toRootKind(comment.rootType()), comment.rootId());
				yield new ReportedImagesResponse(
						contentModerationService.findConfirmedImages(Image.OwnerType.COMMENT, report.getTargetId()));
			}
		};
	}

	/** Transitions {@code PENDING -> REVIEWING} and records {@code REPORT_REVIEW_STARTED} (API-ADM-04). */
	@Override
	@Transactional
	public ReportTransitionResponse startReview(UUID adminId, UUID reportId, String ipAddress) {
		Report report = requireReportInStatus(reportId, Status.PENDING);
		Instant now = clock.instant();
		report.startReview(adminId, now);
		Report saved = reportRepository.saveAndFlush(report);
		recordTransitionAudit(adminId, saved.getId(), ACTION_REVIEW_STARTED, Status.PENDING, Status.REVIEWING,
				ipAddress);
		return toTransitionResponse(saved, now);
	}

	/**
	 * Transitions {@code REVIEWING -> RESOLVED}, records {@code REPORT_RESOLVED}, and notifies reporter and reported
	 * party when active/suspended (API-ADM-05, UC-ADM-004).
	 */
	@Override
	@Transactional
	public ReportTransitionResponse resolveReport(UUID adminId, UUID reportId, String ipAddress) {
		Report report = requireReportInStatus(reportId, Status.REVIEWING);
		Instant now = clock.instant();
		report.resolve(adminId, now);
		Report saved = reportRepository.saveAndFlush(report);
		recordTransitionAudit(adminId, saved.getId(), ACTION_RESOLVED, Status.REVIEWING, Status.RESOLVED, ipAddress);

		notifyIfAccountPresent(saved.getReporterId(), adminId, saved.getId(), Notification.Type.REPORT_RESOLVED,
				"Báo cáo đã được xử lý", "Báo cáo vi phạm bạn gửi đã được quản trị viên xử lý.",
				toRelatedType(saved.getTargetType()), saved.getTargetId());

		Optional<UUID> reportedAccountId = resolveTargetOwnerForNotification(saved.getTargetType(),
				saved.getTargetId());
		reportedAccountId.ifPresent(recipientId -> notifyIfAccountPresent(recipientId, adminId, saved.getId(),
				Notification.Type.REPORT_AGAINST_YOU_RESOLVED, "Thông báo xử lý vi phạm",
				"Một báo cáo liên quan đến nội dung hoặc tài khoản của bạn đã được quản trị viên xử lý.",
				toRelatedType(saved.getTargetType()), saved.getTargetId()));

		return toTransitionResponse(saved, now);
	}

	/** Transitions {@code REVIEWING -> REJECTED}, records {@code REPORT_REJECTED}, and notifies reporter (API-ADM-06). */
	@Override
	@Transactional
	public ReportTransitionResponse rejectReport(UUID adminId, UUID reportId, String ipAddress) {
		Report report = requireReportInStatus(reportId, Status.REVIEWING);
		Instant now = clock.instant();
		report.reject(adminId, now);
		Report saved = reportRepository.saveAndFlush(report);
		recordTransitionAudit(adminId, saved.getId(), ACTION_REJECTED, Status.REVIEWING, Status.REJECTED, ipAddress);

		notifyIfAccountPresent(saved.getReporterId(), adminId, saved.getId(), Notification.Type.REPORT_REJECTED,
				"Báo cáo bị từ chối", "Báo cáo vi phạm bạn gửi không đủ cơ sở để xử lý.",
				toRelatedType(saved.getTargetType()), saved.getTargetId());

		return toTransitionResponse(saved, now);
	}

	/** Reopens {@code REJECTED -> REVIEWING}, records {@code REPORT_REOPENED}, and notifies reporter (API-ADM-07). */
	@Override
	@Transactional
	public ReportTransitionResponse reopenReport(UUID adminId, UUID reportId, String ipAddress) {
		Report report = requireReportInStatus(reportId, Status.REJECTED);
		Instant now = clock.instant();
		report.reopen(adminId, now);
		Report saved = reportRepository.saveAndFlush(report);
		recordTransitionAudit(adminId, saved.getId(), ACTION_REOPENED, Status.REJECTED, Status.REVIEWING, ipAddress);

		notifyIfAccountPresent(saved.getReporterId(), adminId, saved.getId(), Notification.Type.REPORT_REOPENED,
				"Báo cáo được xem xét lại", "Báo cáo vi phạm bạn gửi đã được quản trị viên mở lại để xem xét.",
				toRelatedType(saved.getTargetType()), saved.getTargetId());

		return toTransitionResponse(saved, now);
	}

	private Report requireReportInStatus(UUID reportId, Status expected) {
		Report report = reportRepository.findById(reportId).orElseThrow(AppException::notFound);
		if (report.getStatus() != expected) {
			throw new AppException(ModerationErrorCode.INVALID_REPORT_STATE);
		}
		return report;
	}

	private void recordTransitionAudit(UUID adminId, UUID reportId, String action, Status fromStatus, Status toStatus,
			String ipAddress) {
		auditLogService.record(adminId, action, TARGET_TYPE_REPORT, reportId,
				Map.of("fromStatus", fromStatus.name(), "toStatus", toStatus.name()), ipAddress);
	}

	private void notifyIfAccountPresent(UUID recipientId, UUID actorId, UUID reportId, Notification.Type type,
			String title, String summary, Notification.RelatedType relatedType, UUID relatedId) {
		if (userAccountService.findActiveOrSuspendedById(recipientId).isEmpty()) {
			return;
		}
		notificationService.send(recipientId, actorId, reportId, type, title, summary, relatedType, relatedId);
	}

	private UUID resolveActiveTargetOwnerForReport(TargetType targetType, UUID targetId) {
		return switch (targetType) {
			case ACCOUNT -> userAccountService.findAdminAccountDetail(targetId)
				.filter(account -> account.role() != Role.ADMIN)
				.map(AdminAccountDetailView::id)
				.orElseThrow(AppException::notFound);
			case QUESTION -> requireActiveRoot(RootKind.QUESTION, targetId).authorId();
			case ARTICLE -> requireActiveRoot(RootKind.ARTICLE, targetId).authorId();
			case COMMENT -> {
				CommentView comment = commentModerationService.findComment(targetId)
					.filter(CommentView::active)
					.orElseThrow(AppException::notFound);
				requireActiveRoot(toRootKind(comment.rootType()), comment.rootId());
				yield comment.authorId();
			}
		};
	}

	private Optional<UUID> resolveTargetOwnerForNotification(TargetType targetType, UUID targetId) {
		return switch (targetType) {
			case ACCOUNT -> Optional.of(targetId);
			case QUESTION -> contentModerationService.findRootContent(RootKind.QUESTION, targetId)
				.map(RootContentView::authorId);
			case ARTICLE -> contentModerationService.findRootContent(RootKind.ARTICLE, targetId)
				.map(RootContentView::authorId);
			case COMMENT -> commentModerationService.findComment(targetId).map(CommentView::authorId);
		};
	}

	private RootContentView requireActiveRoot(RootKind kind, UUID id) {
		return contentModerationService.findRootContent(kind, id)
			.filter(RootContentView::active)
			.orElseThrow(AppException::notFound);
	}

	private TargetBatchContext loadBatchContext(List<Report> reports) {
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
			if (comment.rootType() == Comment.RootType.QUESTION) {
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

	private ReportSummary toSummary(Report report, TargetBatchContext batch) {
		AuthorSummary reporter = toAuthorSummary(batch.authors().get(report.getReporterId()), report.getReporterId());
		String excerpt = computeQueueExcerpt(report, batch);
		return new ReportSummary(report.getId(), report.getTargetType(), report.getTargetId(), excerpt,
				report.getReason(), reporter, report.getCreatedAt(), report.getStatus());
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
				RootContentView root = comment.rootType() == Comment.RootType.QUESTION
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

	private static ReportTransitionResponse toTransitionResponse(Report report, Instant fallbackNow) {
		Instant updatedAt = report.getUpdatedAt() != null ? report.getUpdatedAt() : fallbackNow;
		return new ReportTransitionResponse(report.getId(), report.getStatus(), updatedAt);
	}

	private static RootKind toRootKind(Comment.RootType rootType) {
		return rootType == Comment.RootType.QUESTION ? RootKind.QUESTION : RootKind.ARTICLE;
	}

	private static Notification.RelatedType toRelatedType(TargetType targetType) {
		return switch (targetType) {
			case QUESTION -> Notification.RelatedType.QUESTION;
			case ARTICLE -> Notification.RelatedType.ARTICLE;
			case COMMENT -> Notification.RelatedType.COMMENT;
			case ACCOUNT -> Notification.RelatedType.ACCOUNT;
		};
	}

	private static boolean isDuplicateOpenReport(DataIntegrityViolationException ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause.getMessage() != null && cause.getMessage().contains("REPORT_ALREADY_EXISTS")) {
				return true;
			}
		}
		return false;
	}

	private record TargetBatchContext(Map<UUID, AuthorSummaryView> authors, Map<UUID, RootContentView> questions,
			Map<UUID, RootContentView> articles, Map<UUID, CommentView> comments) {
	}

}
