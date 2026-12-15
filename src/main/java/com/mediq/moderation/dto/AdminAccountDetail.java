package com.mediq.moderation.dto;

import java.time.Instant;
import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.user.AccountStatus;

/**
 * Administrative account detail returned by {@code GET /api/v1/admin/accounts/{userId}} (API-ADM-11, UC-ADM-009).
 * {@code suspendedUntil} and {@code suspensionReason} are {@code null} when the account is {@code ACTIVE}.
 */
public record AdminAccountDetail(UUID id, String displayName, String username, Role role, AccountStatus status,
		String email, Instant createdAt, Instant suspendedUntil, String suspensionReason) {
}
