package com.mediq.verification;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.security.Role;
import com.mediq.verification.dto.OwnVerificationStatus;
import com.mediq.verification.dto.SubmissionResult;
import com.mediq.verification.dto.UploadedFile;
import com.mediq.verification.dto.VerificationHistoryItem;
import com.mediq.verification.dto.VerificationSubmission;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Doctor verification endpoints of the applicant under {@code /api/v1/verification-requests} (API-DV-01..05). The
 * review endpoints for Admins live in a separate controller.
 */
@RestController
@RequestMapping("/verification-requests")
public class VerificationController {

	private final VerificationService verificationService;

	public VerificationController(VerificationService verificationService) {
		this.verificationService = verificationService;
	}

	/** First submission; only a NORMAL_USER who never submitted (API-DV-01). */
	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasRole('NORMAL_USER')")
	public ResponseEntity<SubmissionResult> submit(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) String licenseNumber, @RequestParam(required = false) String specialty,
			@RequestParam(required = false) String professionalTitle,
			@RequestParam(required = false) String workplace, @RequestParam(required = false) Integer practiceStartYear,
			@RequestParam(required = false) Boolean consentAccepted,
			@RequestParam(name = "certificateFiles", required = false) List<MultipartFile> certificateFiles) {
		return created(jwt, VerificationType.NEW, licenseNumber, specialty, professionalTitle, workplace,
				practiceStartYear, consentAccepted, certificateFiles);
	}

	/** Submission after a REJECTED or REVOKED request (API-DV-02). */
	@PostMapping(path = "/resubmissions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasRole('NORMAL_USER')")
	public ResponseEntity<SubmissionResult> resubmit(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) String licenseNumber, @RequestParam(required = false) String specialty,
			@RequestParam(required = false) String professionalTitle,
			@RequestParam(required = false) String workplace, @RequestParam(required = false) Integer practiceStartYear,
			@RequestParam(required = false) Boolean consentAccepted,
			@RequestParam(name = "certificateFiles", required = false) List<MultipartFile> certificateFiles) {
		return created(jwt, VerificationType.RESUBMISSION, licenseNumber, specialty, professionalTitle, workplace,
				practiceStartYear, consentAccepted, certificateFiles);
	}

	/** Update of the profile of a verified doctor; the badge stays until an Admin decides (API-DV-03). */
	@PostMapping(path = "/updates", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasRole('VERIFIED_DOCTOR')")
	public ResponseEntity<SubmissionResult> update(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) String licenseNumber, @RequestParam(required = false) String specialty,
			@RequestParam(required = false) String professionalTitle,
			@RequestParam(required = false) String workplace, @RequestParam(required = false) Integer practiceStartYear,
			@RequestParam(required = false) Boolean consentAccepted,
			@RequestParam(name = "certificateFiles", required = false) List<MultipartFile> certificateFiles) {
		return created(jwt, VerificationType.UPDATE, licenseNumber, specialty, professionalTitle, workplace,
				practiceStartYear, consentAccepted, certificateFiles);
	}

	/** Own newest request; the body is private, so it must not be cached (API-DV-04). */
	@GetMapping("/status")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
	public ResponseEntity<OwnVerificationStatus> status(@AuthenticationPrincipal Jwt jwt) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(verificationService.getOwnStatus(UUID.fromString(jwt.getSubject())));
	}

	/** History of own requests; an Admin may pass {@code accountId} (API-DV-05). */
	@GetMapping("/history")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')")
	public PaginationResponse<VerificationHistoryItem> history(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) UUID accountId, @Valid PageQuery query) {
		Role role = Role.valueOf(jwt.getClaimAsString(com.mediq.security.JwtTokenProvider.CLAIM_ROLE));
		return verificationService.getHistory(UUID.fromString(jwt.getSubject()), role, accountId, query);
	}

	private ResponseEntity<SubmissionResult> created(Jwt jwt, VerificationType type, String licenseNumber,
			String specialty, String professionalTitle, String workplace, Integer practiceStartYear,
			Boolean consentAccepted, List<MultipartFile> files) {
		List<UploadedFile> uploaded = new ArrayList<>();
		if (files != null) {
			for (MultipartFile file : files) {
				try {
					uploaded.add(new UploadedFile(file.getOriginalFilename(), file.getBytes()));
				}
				catch (IOException ex) {
					throw new UncheckedIOException(ex);
				}
			}
		}
		VerificationSubmission submission = new VerificationSubmission(licenseNumber, specialty, professionalTitle,
				workplace, practiceStartYear, consentAccepted, uploaded);
		return ResponseEntity.status(HttpStatus.CREATED)
			.body(verificationService.submit(UUID.fromString(jwt.getSubject()), type, submission));
	}

}
