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

/** {@code PUT /api/v1/doctors/me/visibility}: a verified doctor hides or shows the own Doctor Profile (BR-32). */
@RestController
@RequestMapping("/doctors/me")
public class DoctorProfileController {

	private final DoctorProfileService doctorProfileService;

	public DoctorProfileController(DoctorProfileService doctorProfileService) {
		this.doctorProfileService = doctorProfileService;
	}

	@PutMapping("/visibility")
	@PreAuthorize("hasRole('VERIFIED_DOCTOR')")
	public ResponseEntity<VisibilityResponse> setVisibility(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody VisibilityRequest request) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(doctorProfileService.setHidden(UUID.fromString(jwt.getSubject()), request.hidden()));
	}

}
