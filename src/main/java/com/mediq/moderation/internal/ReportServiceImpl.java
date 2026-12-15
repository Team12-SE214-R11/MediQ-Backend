package com.mediq.moderation.internal;

import java.util.List;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.content.ContentModerationService;
import com.mediq.content.ContentModerationService.RootContentView;
import com.mediq.content.ContentModerationService.RootKind;
import com.mediq.moderation.ModerationErrorCode;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.ReportService;
import com.mediq.moderation.dto.ReportCreated;
import com.mediq.moderation.entity.Report;
import com.mediq.moderation.entity.Report.Status;
import com.mediq.moderation.entity.Report.TargetType;
import com.mediq.notification.NotificationService;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.security.Role;
import com.mediq.social.CommentModerationService;
import com.mediq.social.CommentModerationService.CommentView;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AdminAccountDetailView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link ReportService} handling user report submission (API-ADM-01, UC-ADM-001).
 */
@Service
public class ReportServiceImpl implements ReportService {

	private static final List<Status> OPEN_STATUSES = List.of(Status.PENDING, Status.REVIEWING);

	private final ReportRepository reportRepository;
	private final UserAccountService userAccountService;
	private final ContentModerationService contentModerationService;
	private final CommentModerationService commentModerationService;
	private final NotificationService notificationService;

	/** Creates the user report submission service. */
	public ReportServiceImpl(ReportRepository reportRepository, UserAccountService userAccountService,
			ContentModerationService contentModerationService, CommentModerationService commentModerationService,
			NotificationService notificationService) {
		this.reportRepository = reportRepository;
		this.userAccountService = userAccountService;
		this.contentModerationService = contentModerationService;
		this.commentModerationService = commentModerationService;
		this.notificationService = notificationService;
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

		notificationService.send(reporterId, null, saved.getId(), NotificationType.REPORT_CREATED,
				"Báo cáo đã được ghi nhận", "Báo cáo vi phạm của bạn đã được tiếp nhận và đang chờ xem xét.",
				ReportMapper.toRelatedType(targetType), targetId);

		return new ReportCreated(saved.getId(), saved.getTargetType(), saved.getTargetId(), saved.getReason(),
				saved.getStatus(), saved.getCreatedAt());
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
				requireActiveRoot(ReportMapper.toRootKind(comment.rootType()), comment.rootId());
				yield comment.authorId();
			}
		};
	}

	private RootContentView requireActiveRoot(RootKind kind, UUID id) {
		return contentModerationService.findRootContent(kind, id)
			.filter(RootContentView::active)
			.orElseThrow(AppException::notFound);
	}

	private static boolean isDuplicateOpenReport(DataIntegrityViolationException ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause.getMessage() != null && cause.getMessage().contains("REPORT_ALREADY_EXISTS")) {
				return true;
			}
		}
		return false;
	}

}
