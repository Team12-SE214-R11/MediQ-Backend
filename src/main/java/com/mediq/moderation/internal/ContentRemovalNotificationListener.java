package com.mediq.moderation.internal;

import com.mediq.notification.NotificationService;
import com.mediq.user.UserAccountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers Admin-removal notifications after the removal commits, each in its own transaction, so a notification
 * failure can never roll back the removal (API-ADM-09, PR #47 section 5.2).
 */
@Component
class ContentRemovalNotificationListener {

	private static final Logger log = LoggerFactory.getLogger(ContentRemovalNotificationListener.class);

	private final NotificationService notificationService;
	private final UserAccountService userAccountService;
	private final TransactionTemplate requiresNewTx;

	ContentRemovalNotificationListener(NotificationService notificationService, UserAccountService userAccountService,
			PlatformTransactionManager transactionManager) {
		this.notificationService = notificationService;
		this.userAccountService = userAccountService;
		this.requiresNewTx = new TransactionTemplate(transactionManager);
		this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void onContentRemoved(ContentRemovalNotices event) {
		for (var notice : event.notices()) {
			try {
				requiresNewTx.executeWithoutResult(status -> {
					if (userAccountService.findActiveOrSuspendedById(notice.recipientId()).isPresent()) {
						notificationService.send(notice.recipientId(), null, notice.eventId(), notice.type(),
								notice.title(), notice.summary(), notice.relatedType(), notice.relatedId());
					}
				});
			}
			catch (RuntimeException ex) {
				// The exception may carry row data (NFR-05.7). Log only the ids.
				log.error("Could not deliver {} notification for target {}", notice.type(), notice.relatedId());
			}
		}
	}

}
