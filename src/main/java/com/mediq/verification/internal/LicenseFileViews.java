package com.mediq.verification.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.api.ApiWebConfig;
import com.mediq.verification.LicenseFileRepository;
import com.mediq.verification.dto.LicenseFileView;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.LicenseFile;

import org.springframework.stereotype.Component;

/** Builds the file list of one request, with a download URL only while the evidence may still be read (BR-33). */
@Component
public class LicenseFileViews {

	private final LicenseFileRepository licenseFiles;

	private final LicenseUrlSigner signer;

	private final Clock clock;

	public LicenseFileViews(LicenseFileRepository licenseFiles, LicenseUrlSigner signer, Clock clock) {
		this.licenseFiles = licenseFiles;
		this.signer = signer;
		this.clock = clock;
	}

	List<LicenseFileView> of(DoctorVerification request, UUID viewerId) {
		return licenseFiles.findByVerificationIdOrderByUploadedAtAscIdAsc(request.getId())
			.stream()
			.map(file -> view(request, file, viewerId))
			.toList();
	}

	boolean anyPurged(UUID requestId) {
		return licenseFiles.findByVerificationIdOrderByUploadedAtAscIdAsc(requestId)
			.stream()
			.anyMatch(file -> file.getPurgedAt() != null);
	}

	/** Checked both when a URL is issued and every time it is used. */
	boolean readable(DoctorVerification request, LicenseFile file) {
		Instant purgeAt = request.getLicenseFilesPurgeAt();
		return request.getIdentityPurgedAt() == null && request.getLicenseFilesPurgeStartedAt() == null
				&& file.getPurgedAt() == null && (purgeAt == null || purgeAt.isAfter(clock.instant()));
	}

	private LicenseFileView view(DoctorVerification request, LicenseFile file, UUID viewerId) {
		String url = null;
		Instant expiresAt = null;
		if (readable(request, file)) {
			expiresAt = signer.expiry(request.getLicenseFilesPurgeAt());
			long expires = expiresAt.getEpochSecond();
			url = ApiWebConfig.API_PREFIX + "/verification-requests/files/" + file.getId() + "?expires=" + expires
					+ "&signature=" + signer.sign(viewerId, file.getId(), expires);
		}
		boolean hideName = request.getIdentityPurgedAt() != null || file.getPurgedAt() != null;
		return new LicenseFileView(file.getId(), hideName ? null : file.getOriginalFilename(), file.getMimeType(),
				file.getSizeBytes(), file.getUploadedAt(), file.getPurgedAt(), url, expiresAt);
	}

}
