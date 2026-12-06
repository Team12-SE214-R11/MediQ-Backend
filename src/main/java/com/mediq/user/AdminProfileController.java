package com.mediq.user;

import java.util.UUID;

import com.mediq.user.dto.AdminProfile;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The ADMIN's own profile (API-ADM-18, REQ-AUTH-003). {@code /users/me} stays closed to ADMIN (REQ-USR-001). */
@RestController
@RequestMapping("/admin/me")
@PreAuthorize("hasRole('ADMIN')")
public class AdminProfileController {

	private final UserProfileService userProfileService;

	public AdminProfileController(UserProfileService userProfileService) {
		this.userProfileService = userProfileService;
	}

	@GetMapping
	public AdminProfile getAdminProfile(@AuthenticationPrincipal Jwt jwt) {
		return userProfileService.getAdminProfile(UUID.fromString(jwt.getSubject()));
	}

}
