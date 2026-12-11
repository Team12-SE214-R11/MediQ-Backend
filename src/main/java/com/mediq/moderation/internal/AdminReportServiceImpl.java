package com.mediq.moderation.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ContentModerationService;
import com.mediq.content.ContentModerationService.ImageOwnerType;
import com.mediq.content.ContentModerationService.RootContentView;
import com.mediq.content.ContentModerationService.RootKind;
import com.mediq.moderation.AdminReportService;
import com.mediq.moderation.ModerationErrorCode;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.dto.ReportDetail;
import com.mediq.moderation.dto.ReportSummary;
import com.mediq.moderation.dto.ReportTransitionResponse;
import com.mediq.moderation.dto.ReportedImagesResponse;
import com.mediq.moderation.entity.Report;
import com.mediq.moderation.entity.Report.Status;
import com.mediq.moderation.entity.Report.TargetType;
import com.mediq.notification.NotificationService;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.social.CommentModerationService;
import com.mediq.social.CommentModerationService.CommentView;
import com.mediq.user.UserAccountService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link AdminReportService} managing report queue inspection, state transitions, audit
 * history, and notifications (API-ADM-02..08, UC-ADM-002..007).
 */
@Service
public class AdminReportServiceImpl implements AdminReportService {

	private final ReportRepository reportRepository;
	private final UserAccountService userAccountService;
	private final ContentModerationService contentModerationService;
	private final CommentModerationService commentModerationService;
	private final AuditLogService auditLogService;
	private final NotificationService notificationService;
	private final ReportMapper reportMapper;
	private final Clock clock;

	/** Creates the admin report moderation service. */
	public AdminReportServiceImpl(ReportRepository reportRepository, UserAccountService userAccountService,
			ContentModerationService contentModerationService, CommentModerationService commentModerationService,
			AuditLogService auditLogService, NotificationService notificationService, ReportMapper reportMapper,
			Clock clock) {
		this.reportRepository = reportRepository;
		this.userAccountService = userAccountService;
		this.contentModerationService = contentModerationService;
		this.commentModerationService = commentModerationService;
		this.auditLogService = auditLogService;
		this.notificationService = notificationService;
		this.reportMapper = reportMapper;
		this.clock = clock;
	}

	/** Lists reports matching optional filters without mutating report status (API-ADM-02, UC-ADM-002). */
	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<ReportSummary> listReports(PageQuery query, Status status, TargetType targetType,
			UUID relatedUserId) {
		Page<Report> page = reportRepository.findQueue(status == null ? null : status.name(),
				targetType == null ? null : targetType.name(), relatedUserId,
				PageRequest.of(query.page() - 1, query.size()));

		ReportMapper.TargetBatchContext batch = reportMapper.loadBatchContext(page.getContent());
		return PaginationResponse.from(page, report -> reportMapper.toSummary(report, batch));
	}

	/** Loads full report details, reconstructed audit history, and target context (API-ADM-03, UC-ADM-002). */
	@Override
	@Transactional(readOnly = true)
	public ReportDetail getReportDetail(UUID reportId) {
		Report report = reportRepository.findById(reportId).orElseThrow(AppException::notFound);
		return reportMapper.toDetail(report);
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
						contentModerationService.findConfirmedImages(ImageOwnerType.QUESTION, report.getTargetId()));
			}
			case ARTICLE -> {
				requireActiveRoot(RootKind.ARTICLE, report.getTargetId());
				yield new ReportedImagesResponse(
						contentModerationService.findConfirmedImages(ImageOwnerType.ARTICLE, report.getTargetId()));
			}
			case COMMENT -> {
				CommentView comment = commentModerationService.findComment(report.getTargetId())
					.filter(CommentView::active)
					.orElseThrow(AppException::notFound);
				requireActiveRoot(ReportMapper.toRootKind(comment.rootType()), comment.rootId());
				yield new ReportedImagesResponse(
						contentModerationService.findConfirmedImages(ImageOwnerType.COMMENT, report.getTargetId()));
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
		recordTransitionAudit(adminId, saved.getId(), ReportMapper.ACTION_REVIEW_STARTED, Status.PENDING,
				Status.REVIEWING, ipAddress);
		return ReportMapper.toTransitionResponse(saved, now);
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
		recordTransitionAudit(adminId, saved.getId(), ReportMapper.ACTION_RESOLVED, Status.REVIEWING, Status.RESOLVED,
				ipAddress);

		// Each transition gets its own eventId so REOPEN -> RESOLVE/REJECT cycles do not collide on uq_notifications.
		UUID eventId = UUID.randomUUID();
		notifyIfAccountPresent(saved.getReporterId(), adminId, eventId, NotificationType.REPORT_RESOLVED,
				"Báo cáo đã được xử lý", "Báo cáo vi phạm bạn gửi đã được quản trị viên xử lý.",
				ReportMapper.toRelatedType(saved.getTargetType()), saved.getTargetId());

		Optional<UUID> reportedAccountId = resolveTargetOwnerForNotification(saved.getTargetType(),
				saved.getTargetId());
		reportedAccountId.ifPresent(recipientId -> notifyIfAccountPresent(recipientId, adminId, eventId,
				NotificationType.REPORT_AGAINST_YOU_RESOLVED, "Thông báo xử lý vi phạm",
				"Một báo cáo liên quan đến nội dung hoặc tài khoản của bạn đã được quản trị viên xử lý.",
				ReportMapper.toRelatedType(saved.getTargetType()), saved.getTargetId()));

		return ReportMapper.toTransitionResponse(saved, now);
	}

	/** Transitions {@code REVIEWING -> REJECTED}, records {@code REPORT_REJECTED}, and notifies reporter (API-ADM-06). */
	@Override
	@Transactional
	public ReportTransitionResponse rejectReport(UUID adminId, UUID reportId, String ipAddress) {
		Report report = requireReportInStatus(reportId, Status.REVIEWING);
		Instant now = clock.instant();
		report.reject(adminId, now);
		Report saved = reportRepository.saveAndFlush(report);
		recordTransitionAudit(adminId, saved.getId(), ReportMapper.ACTION_REJECTED, Status.REVIEWING, Status.REJECTED,
				ipAddress);

		UUID eventId = UUID.randomUUID();
		notifyIfAccountPresent(saved.getReporterId(), adminId, eventId, NotificationType.REPORT_REJECTED,
				"Báo cáo bị từ chối", "Báo cáo vi phạm bạn gửi không đủ cơ sở để xử lý.",
				ReportMapper.toRelatedType(saved.getTargetType()), saved.getTargetId());

		return ReportMapper.toTransitionResponse(saved, now);
	}

	/** Reopens {@code REJECTED -> REVIEWING}, records {@code REPORT_REOPENED}, and notifies reporter (API-ADM-07). */
	@Override
	@Transactional
	public ReportTransitionResponse reopenReport(UUID adminId, UUID reportId, String ipAddress) {
		Report report = requireReportInStatus(reportId, Status.REJECTED);
		Instant now = clock.instant();
		report.reopen(adminId, now);
		Report saved = reportRepository.saveAndFlush(report);
		recordTransitionAudit(adminId, saved.getId(), ReportMapper.ACTION_REOPENED, Status.REJECTED, Status.REVIEWING,
				ipAddress);

		UUID eventId = UUID.randomUUID();
		notifyIfAccountPresent(saved.getReporterId(), adminId, eventId, NotificationType.REPORT_REOPENED,
				"Báo cáo được xem xét lại", "Báo cáo vi phạm bạn gửi đã được quản trị viên mở lại để xem xét.",
				ReportMapper.toRelatedType(saved.getTargetType()), saved.getTargetId());

		return ReportMapper.toTransitionResponse(saved, now);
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
		auditLogService.record(adminId, action, ReportMapper.TARGET_TYPE_REPORT, reportId,
				Map.of("fromStatus", fromStatus.name(), "toStatus", toStatus.name()), ipAddress);
	}

	private void notifyIfAccountPresent(UUID recipientId, UUID actorId, UUID eventId, NotificationType type,
			String title, String summary, NotificationRelatedType relatedType, UUID relatedId) {
		if (userAccountService.findActiveOrSuspendedById(recipientId).isEmpty()) {
			return;
		}
		notificationService.send(recipientId, actorId, eventId, type, title, summary, relatedType, relatedId);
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

}
