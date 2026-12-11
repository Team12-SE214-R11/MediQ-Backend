package com.mediq.verification.dto;

/**
 * Response of API-DV-04. {@code hasPending} does not depend on {@code latestRequest}; a request that was never made
 * gives {@code latestRequest = null}, not a 404.
 */
public record OwnVerificationStatus(boolean hasPending, OwnVerificationRequest latestRequest) {
}
