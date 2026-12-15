package com.mediq.moderation.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.mediq.audit.AuditLogService;
import com.mediq.content.ContentModerationService;
import com.mediq.content.ContentModerationService.RootContentView;
import com.mediq.content.ContentModerationService.RootKind;
import com.mediq.moderation.ContentRemovalService;
import com.mediq.moderation.ContentType;
import com.mediq.moderation.ReportRepository;
import com.mediq.moderation.dto.ContentRemovalResponse;
import com.mediq.moderation.entity.Report;
import com.mediq.moderation.entity.Report.TargetType;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.social.CommentModerationService;
import com.mediq.social.CommentModerationService.CascadedCommentView;
import com.mediq.social.CommentModerationService.CommentRootType;
import com.mediq.social.CommentModerationService.CommentView;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link ContentRemovalService} executing atomic cascade removals, closing open reports on
 * removed and cascaded targets, and recording audit/notifications (API-ADM-09, UC-ADM-008).
 */
@Service
public class ContentRemovalServiceImpl implements ContentRemovalService {

	private static final String ACTION_CONTENT_REMOVED = "CONTENT_REMOVED";
	private static final String DEFAULT_REMOVAL_NOTE = "Nội dung đã bị quản trị viên gỡ bỏ";
	private static final String CASCADE_REMOVAL_NOTE = "Nội dung cha đã bị quản trị viên gỡ bỏ";

	private final ContentModerationService contentModerationService;
	private final CommentModerationService commentModerationService;
	private final ReportRepository reportRepository;
	private final ApplicationEventPublisher eventPublisher;
	private final AuditLogService auditLogService;

	/** Creates the service with content, comment, report, user, notification, and audit collaborators. */
	public ContentRemovalServiceImpl(ContentModerationService contentModerationService,
			CommentModerationService commentModerationService, ReportRepository reportRepository,
			ApplicationEventPublisher eventPublisher, AuditLogService auditLogService) {
		this.contentModerationService = contentModerationService;
		this.commentModerationService = commentModerationService;
		this.reportRepository = reportRepository;
		this.eventPublisher = eventPublisher;
		this.auditLogService = auditLogService;
	}

	/**
	 * Removes the target content in one transaction (letting PostgreSQL triggers cascade comments and images), records
	 * {@code CONTENT_REMOVED}, closes open reports on both the removed target and cascaded child comments, and queues
	 * notifications that are delivered only after this transaction commits (PR #47 section 5.2).
	 */
	@Override
	@Transactional
	public ContentRemovalResponse removeContent(UUID adminId, ContentType contentType, UUID contentId, String reason,
			String ipAddress) {
		Instant deletedAt = switch (contentType) {
			case QUESTION -> contentModerationService.removeRootContentByAdmin(RootKind.QUESTION, contentId);
			case ARTICLE -> contentModerationService.removeRootContentByAdmin(RootKind.ARTICLE, contentId);
			case COMMENT -> commentModerationService.removeCommentByAdmin(contentId);
		};
		String normalizedReason = (reason == null || reason.isBlank()) ? null : reason.strip();
		Map<String, Object> metadata = new LinkedHashMap<>();
		metadata.put("reason", normalizedReason);
		auditLogService.record(adminId, ACTION_CONTENT_REMOVED, contentType.name(), contentId, metadata, ipAddress);

		List<ContentRemovalNotices.Notice> notices = new ArrayList<>();
		TargetType primaryTargetType = TargetType.valueOf(contentType.name());
		String primaryNote = normalizedReason != null ? normalizedReason : DEFAULT_REMOVAL_NOTE;
		UUID primaryOwnerId = resolveOwnerId(contentType, contentId);
		closeReportsAndNotify(adminId, primaryTargetType, List.of(contentId),
				primaryOwnerId != null ? Map.of(contentId, primaryOwnerId) : Map.of(), primaryNote, "CONTENT_REMOVED",
				deletedAt, ipAddress, notices);

		List<CascadedCommentView> cascadedComments = findCascadedComments(contentType, contentId, deletedAt);
		if (!cascadedComments.isEmpty()) {
			List<UUID> cascadedIds = cascadedComments.stream().map(CascadedCommentView::id).toList();
			Map<UUID, UUID> commentOwners = cascadedComments.stream()
				.collect(Collectors.toMap(CascadedCommentView::id, CascadedCommentView::authorId));
			String cascadeReason = contentType == ContentType.COMMENT ? "CASCADE_FROM_PARENT" : "CASCADE_FROM_ROOT";
			closeReportsAndNotify(adminId, TargetType.COMMENT, cascadedIds, commentOwners, CASCADE_REMOVAL_NOTE,
					cascadeReason, deletedAt, ipAddress, notices);
		}
		if (!notices.isEmpty()) {
			eventPublisher.publishEvent(new ContentRemovalNotices(notices));
		}

		return new ContentRemovalResponse(contentType, contentId, "DELETED", deletedAt);
	}

	private UUID resolveOwnerId(ContentType contentType, UUID contentId) {
		return switch (contentType) {
			case QUESTION -> contentModerationService.findRootContent(RootKind.QUESTION, contentId)
				.map(RootContentView::authorId)
				.orElse(null);
			case ARTICLE -> contentModerationService.findRootContent(RootKind.ARTICLE, contentId)
				.map(RootContentView::authorId)
				.orElse(null);
			case COMMENT -> commentModerationService.findComment(contentId).map(CommentView::authorId).orElse(null);
		};
	}

	private List<CascadedCommentView> findCascadedComments(ContentType contentType, UUID contentId,
			Instant deletedAt) {
		return switch (contentType) {
			case QUESTION -> commentModerationService.findCascadedByRootRemoval(CommentRootType.QUESTION, contentId,
					deletedAt);
			case ARTICLE -> commentModerationService.findCascadedByRootRemoval(CommentRootType.ARTICLE, contentId,
					deletedAt);
			case COMMENT -> commentModerationService.findComment(contentId)
				.map(comment -> commentModerationService.findCascadedByParentRemoval(comment.rootType(),
						comment.rootId(), deletedAt))
				.orElse(List.of());
		};
	}

	private void closeReportsAndNotify(UUID adminId, TargetType targetType, List<UUID> targetIds,
			Map<UUID, UUID> ownerByTargetId, String resolutionNote, String auditReason, Instant now,
			String ipAddress, List<ContentRemovalNotices.Notice> notices) {
		List<Report> openReports = reportRepository.lockOpenAgainstContents(targetType, targetIds);
		if (openReports.isEmpty()) {
			return;
		}
		reportRepository.resolveOpenAgainstContentsByAdmin(targetType, targetIds, adminId, resolutionNote, now);
		NotificationRelatedType relatedType = ReportMapper.toRelatedType(targetType);
		Set<UUID> notifiedTargets = new LinkedHashSet<>();

		for (Report report : openReports) {
			auditLogService.record(adminId, ReportMapper.ACTION_RESOLVED, ReportMapper.TARGET_TYPE_REPORT,
					report.getId(), Map.of("fromStatus", report.getStatus().name(), "toStatus", "RESOLVED", "reason",
							auditReason),
					ipAddress);

			// Report ids are final after RESOLVED, so a retry reuses the same event id (UNIQUE event_id, recipient, type).
			notices.add(new ContentRemovalNotices.Notice(report.getReporterId(), report.getId(),
					NotificationType.REPORT_RESOLVED, "Báo cáo đã được xử lý",
					"Nội dung bạn báo cáo đã bị quản trị viên gỡ bỏ.", relatedType, report.getTargetId()));

			if (notifiedTargets.add(report.getTargetId())) {
				UUID ownerId = ownerByTargetId.get(report.getTargetId());
				if (ownerId != null) {
					notices.add(new ContentRemovalNotices.Notice(ownerId, report.getTargetId(),
							NotificationType.REPORT_AGAINST_YOU_RESOLVED, "Nội dung của bạn đã bị gỡ bỏ",
							"Nội dung của bạn đã bị quản trị viên gỡ bỏ do vi phạm quy định cộng đồng.", relatedType,
							report.getTargetId()));
				}
			}
		}
	}

}
