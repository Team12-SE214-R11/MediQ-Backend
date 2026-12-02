package com.mediq.common.api;

/**
 * Body of the few endpoints whose contract returns only a sentence for the user (OpenAPI {@code MessageResponse}).
 * Other successful responses carry no message (SRS 3.1.4.4).
 */
public record MessageResponse(String message) {
}
