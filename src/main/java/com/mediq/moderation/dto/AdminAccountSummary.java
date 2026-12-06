package com.mediq.moderation.dto;

import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.user.AccountStatus;

/**
 * Administrative account summary returned by {@code GET /api/v1/admin/accounts} (API-ADM-10, UC-ADM-009).
 */
public record AdminAccountSummary(UUID id, String displayName, String username, Role role, AccountStatus status) {
}
