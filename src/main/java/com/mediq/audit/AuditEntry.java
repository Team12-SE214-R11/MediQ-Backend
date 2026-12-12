package com.mediq.audit;

import java.time.Instant;
import java.util.Map;

/**
 * One audit row as another module reads it back: the context the action stored and when it was written. The module
 * that reads it must not trust the shape of {@code metadata} (it is free-form JSON) and checks every key it uses.
 */
public record AuditEntry(Map<String, Object> metadata, Instant createdAt) {
}
