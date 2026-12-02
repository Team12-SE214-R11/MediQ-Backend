package com.mediq.common.api;

import java.util.UUID;

/**
 * The three addresses of an uploaded image (OpenAPI {@code ImageInfo}, CI-05). Used by content, comments, reports and
 * avatars, so it lives here. The URLs are absolute and never contain a storage key or any user identity (NFR-04.12).
 *
 * @param originalUrl the file as uploaded
 * @param displayUrl longest side at most 1920 px
 * @param thumbnailUrl longest side at most 400 px
 */
public record ImageInfo(UUID imageId, String originalUrl, String displayUrl, String thumbnailUrl) {
}
