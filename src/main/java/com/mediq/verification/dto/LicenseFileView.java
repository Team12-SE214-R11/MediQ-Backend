package com.mediq.verification.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Evidence metadata for its owner. {@code downloadUrl} and {@code downloadUrlExpiresAt} are null until the
 * authenticated download path exists; the contract allows null and a client must handle it. Never carries a key.
 */
public record LicenseFileView(UUID id, String originalFilename, String mimeType, long sizeBytes, Instant uploadedAt,
		Instant purgedAt, String downloadUrl, Instant downloadUrlExpiresAt) {
}
