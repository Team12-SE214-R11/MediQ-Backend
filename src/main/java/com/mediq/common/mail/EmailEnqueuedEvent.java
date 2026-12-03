package com.mediq.common.mail;

import java.util.UUID;

/** Published inside the caller's transaction so outbox dispatch runs immediately after commit. */
public record EmailEnqueuedEvent(UUID outboxId) {
}
