package com.mediq.moderation.dto;

import java.util.List;

import com.mediq.common.api.ImageInfo;

/**
 * Read-only list of {@code CONFIRMED} images attached to reported content (API-ADM-08, UC-ADM-007).
 */
public record ReportedImagesResponse(List<ImageInfo> images) {
}
