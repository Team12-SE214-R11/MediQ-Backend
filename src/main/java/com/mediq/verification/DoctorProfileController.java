package com.mediq.verification;

import java.util.UUID;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.verification.dto.DoctorProfileView;
import com.mediq.verification.dto.VisibilityRequest;
import com.mediq.verification.dto.VisibilityResponse;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Doctor Profile endpoints under {@code /api/v1/doctors}: {@code PUT /me/visibility} (API-DV-13), where the owner, a
 * verified doctor or one whose approval was revoked, hides or shows the profile (BR-32); and {@code GET /{userId}}
 * (API-DV-11), the public profile.
 */
@RestController
@RequestMapping("/doctors")
public class DoctorProfileController {

	private final DoctorProfileService doctorProfileService;

	public DoctorProfileController(DoctorProfileService doctorProfileService) {
		this.doctorProfileService = doctorProfileService;
	}

	@PutMapping("/me/visibility")
	@PreAuthorize("hasAnyRole('VERIFIED_DOCTOR', 'NORMAL_USER')")
	public ResponseEntity<VisibilityResponse> setVisibility(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody VisibilityRequest request) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(doctorProfileService.setHidden(UUID.fromString(jwt.getSubject()), request.hidden(),
					request.consentAccepted()));
	}

	/** Not cached: {@code pendingUpdate} and a hidden profile depend on who asks. */
	@GetMapping("/{userId}")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')")
	public ResponseEntity<DoctorProfileView> getProfile(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
		Role role = Role.valueOf(jwt.getClaimAsString(JwtTokenProvider.CLAIM_ROLE));
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(doctorProfileService.getProfile(UUID.fromString(jwt.getSubject()), role, userId));
	}

}
