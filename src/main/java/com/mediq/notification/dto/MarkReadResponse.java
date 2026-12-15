package com.mediq.notification.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.notification.entity.Notification.Status;

public record MarkReadResponse(UUID id, Status status, Instant readAt) {
}
