package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.user.AccountStatus;

/**
 * Response returned after suspending an account via {@code POST /api/v1/admin/accounts/{userId}/suspend} (API-ADM-12).
 */
public record SuspendedAccountResponse(UUID id, AccountStatus status, Instant suspendedUntil) {
}
