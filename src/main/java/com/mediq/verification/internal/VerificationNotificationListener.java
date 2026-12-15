package com.mediq.verification.internal;

import com.mediq.notification.NotificationService;
import com.mediq.notification.NotificationService.NotificationRelatedType;
import com.mediq.notification.NotificationService.NotificationType;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.VerificationHistoryRepository;
import com.mediq.verification.entity.VerificationHistoryEntry.DecisionRecorded;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Resolve the applicant inside verification, without exposing the request or licence data to notification. */
@Component
class VerificationNotificationListener {

	private static final int SUMMARY_LIMIT = 500;

	private final VerificationHistoryRepository history;
	private final DoctorVerificationRepository verifications;
	private final NotificationService notifications;

	VerificationNotificationListener(VerificationHistoryRepository history, DoctorVerificationRepository verifications,
			NotificationService notifications) {
		this.history = history;
		this.verifications = verifications;
		this.notifications = notifications;
	}

	@EventListener
	void onDecision(DecisionRecorded event) {
		var entry = history.findById(event.historyId()).orElseThrow();
		var request = verifications.findById(entry.getVerificationId()).orElseThrow();
		switch (entry.getAction()) {
			case APPROVED -> notifications.send(request.getAccountId(), entry.getActorId(), entry.getId(),
					NotificationType.VERIFICATION_APPROVED, "Hồ sơ xác minh đã được phê duyệt",
					"Chúc mừng! Hồ sơ xác minh bác sĩ của bạn đã được phê duyệt.",
					NotificationRelatedType.DOCTOR_VERIFICATION, request.getId());
			case REJECTED -> notifications.send(request.getAccountId(), entry.getActorId(), entry.getId(),
					NotificationType.VERIFICATION_REJECTED, "Hồ sơ xác minh bác sĩ bị từ chối",
					summary(entry.getReason(), request.getRejectionReason()), NotificationRelatedType.DOCTOR_VERIFICATION,
					request.getId());
			case REVOKED -> notifications.send(request.getAccountId(), entry.getActorId(), entry.getId(),
					NotificationType.VERIFICATION_REVOKED, "Xác minh bác sĩ đã bị thu hồi",
					summary(entry.getReason(), request.getRevocationReason()), NotificationRelatedType.DOCTOR_VERIFICATION,
					request.getId());
		}
	}

	// The full reason (up to 1,000 characters) stays in history. PostgreSQL counts Unicode code points.
	private static String summary(String historyReason, String decisionReason) {
		String reason = historyReason == null || historyReason.isBlank() ? decisionReason : historyReason;
		if (reason == null || reason.isBlank()) {
			return "Vui lòng xem chi tiết trong hồ sơ xác minh bác sĩ của bạn.";
		}
		if (reason.codePointCount(0, reason.length()) <= SUMMARY_LIMIT) {
			return reason;
		}
		return reason.substring(0, reason.offsetByCodePoints(0, SUMMARY_LIMIT - 1)) + "…";
	}
}
