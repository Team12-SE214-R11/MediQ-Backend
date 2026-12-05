package com.mediq.user.dto;

import java.util.UUID;

import com.mediq.user.AccountStatus;

/**
 * Public view of a member and the caller's own profile (OpenAPI {@code PublicProfile}). Never carries the email,
 * password hash, TOTP secret or storage keys.
 *
 * @param avatarUrl thumbnail URL, or null when there is no avatar
 * @param bio null when never set, empty string when the member cleared it
 * @param verifiedDoctor Doctor Badge, derived on read (BR-05)
 * @param status ACTIVE or SUSPENDED
 * @param doctorProfileUrl link to the Doctor Profile, or null when there is none or it is hidden
 */
public record PublicProfile(UUID id, String username, String displayName, String avatarUrl, String bio,
		boolean verifiedDoctor, AccountStatus status, String doctorProfileUrl) {
}
