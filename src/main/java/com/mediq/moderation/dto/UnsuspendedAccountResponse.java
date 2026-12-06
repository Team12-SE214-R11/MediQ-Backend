package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.user.AccountStatus;

/**
 * Response returned after unsuspending an account via {@code POST /api/v1/admin/accounts/{userId}/unsuspend}
 * (API-ADM-13).
 */
public record UnsuspendedAccountResponse(UUID id, AccountStatus status, Instant suspendedUntil) {
}
