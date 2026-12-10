package com.mediq.verification;

import java.util.UUID;

import com.mediq.verification.dto.VisibilityRequest;
import com.mediq.verification.dto.VisibilityResponse;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code PUT /api/v1/doctors/me/visibility} (API-DV-13): the owner of a Doctor Profile, a verified doctor or one whose
 * approval was revoked, hides or shows it (BR-32). The service refuses a NORMAL_USER who has no profile.
 */
@RestController
@RequestMapping("/doctors/me")
public class DoctorProfileController {

	private final DoctorProfileService doctorProfileService;

	public DoctorProfileController(DoctorProfileService doctorProfileService) {
		this.doctorProfileService = doctorProfileService;
	}

	@PutMapping("/visibility")
	@PreAuthorize("hasAnyRole('VERIFIED_DOCTOR', 'NORMAL_USER')")
	public ResponseEntity<VisibilityResponse> setVisibility(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody VisibilityRequest request) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(doctorProfileService.setHidden(UUID.fromString(jwt.getSubject()), request.hidden()));
	}

}
