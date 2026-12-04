package com.mediq.auth.dto;

import java.time.Instant;
import java.util.UUID;

/** Safe Passkey projection exposed to clients; excludes raw credential IDs, public keys, and counters. */
public record PasskeySummary(UUID id, String name, Instant createdAt, Instant lastUsedAt) {
}
