package com.mediq.verification;

import java.util.UUID;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Serves the {@code downloadUrl} of an evidence file; needs the Bearer token as well as the signature. */
@RestController
@RequestMapping("/verification-requests/files")
public class LicenseFileController {

	private final LicenseFileService licenseFileService;

	public LicenseFileController(LicenseFileService licenseFileService) {
		this.licenseFileService = licenseFileService;
	}

	@GetMapping("/{fileId}")
	@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR', 'ADMIN')")
	public ResponseEntity<byte[]> download(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID fileId,
			@RequestParam long expires, @RequestParam String signature) {
		Role role = Role.valueOf(jwt.getClaimAsString(JwtTokenProvider.CLAIM_ROLE));
		LicenseFileService.Content content = licenseFileService.read(UUID.fromString(jwt.getSubject()), role, fileId,
				expires, signature);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.header("X-Content-Type-Options", "nosniff")
			.contentType(MediaType.parseMediaType(content.mimeType()))
			.body(content.bytes());
	}

}
