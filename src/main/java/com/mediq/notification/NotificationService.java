package com.mediq.notification;

import java.util.UUID;

/** In-app delivery in the caller's business transaction (FR-09, BR-19). */
public interface NotificationService {

	/**
	 * Reuse the event id on retries. A new decision on the same report or verification has its own id.
	 * System acknowledgements have a null actor. A recipient's own actions are skipped.
	 */
	void send(UUID recipientId, UUID actorId, UUID eventId, NotificationType type, String title, String summary,
			NotificationRelatedType relatedType, UUID relatedId);

	/** Auto-resolution is delivered as one independent batch after the deletion commits (PR #47). */
	void sendAfterDeletion(ReportsResolvedByDeletion event);

	enum NotificationType {
		COMMENT_ON_QUESTION,
		COMMENT_ON_ARTICLE,
		REPLY_TO_COMMENT,
		VERIFICATION_APPROVED,
		VERIFICATION_REJECTED,
		VERIFICATION_REVOKED,
		REPORT_CREATED,
		REPORT_RESOLVED,
		REPORT_REJECTED,
		REPORT_REOPENED,
		REPORT_AGAINST_YOU_RESOLVED
	}

	enum NotificationRelatedType {
		QUESTION,
		ARTICLE,
		COMMENT,
		DOCTOR_VERIFICATION,
		ACCOUNT
	}
}
