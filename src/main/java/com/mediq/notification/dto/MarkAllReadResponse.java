package com.mediq.notification.dto;

import java.time.Instant;

public record MarkAllReadResponse(long updatedCount, Instant readAt) {
}
