package com.mediq.verification.dto;

import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.user.AccountStatus;

/** The applicant as only an Admin sees it; {@code email} is null once the account is deleted (BR-28). */
public record AdminApplicant(UUID id, String username, String displayName, String avatarUrl, boolean verifiedDoctor,
		String email, Role role, AccountStatus status) {
}
