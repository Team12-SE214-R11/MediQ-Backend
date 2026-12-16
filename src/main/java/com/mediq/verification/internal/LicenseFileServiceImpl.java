package com.mediq.verification.internal;

import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.LicenseFileRepository;
import com.mediq.verification.LicenseFileService;
import com.mediq.verification.LicenseStorage;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.LicenseFile;

import org.springframework.stereotype.Service;

/** Not {@code @Transactional}: the object store is read outside a database transaction. */
@Service
class LicenseFileServiceImpl implements LicenseFileService {

	private final LicenseFileRepository licenseFiles;

	private final DoctorVerificationRepository verifications;

	private final UserAccountService userAccounts;

	private final LicenseStorage storage;

	private final LicenseUrlSigner signer;

	private final LicenseFileViews views;

	LicenseFileServiceImpl(LicenseFileRepository licenseFiles, DoctorVerificationRepository verifications,
			UserAccountService userAccounts, LicenseStorage storage, LicenseUrlSigner signer, LicenseFileViews views) {
		this.licenseFiles = licenseFiles;
		this.verifications = verifications;
		this.userAccounts = userAccounts;
		this.storage = storage;
		this.signer = signer;
		this.views = views;
	}

	@Override
	public Content read(UUID viewerId, Role viewerRole, UUID fileId, long expires, String signature) {
		if (!signer.isValid(viewerId, fileId, expires, signature)) {
			throw AppException.notFound();
		}
		LicenseFile file = licenseFiles.findById(fileId).orElseThrow(AppException::notFound);
		DoctorVerification request = verifications.findById(file.getVerificationId())
			.orElseThrow(AppException::notFound);
		boolean active = userAccounts.findActiveOrSuspendedById(viewerId)
			.filter(account -> account.status() == AccountStatus.ACTIVE)
			.isPresent();
		boolean allowed = viewerRole == Role.ADMIN || request.getAccountId().equals(viewerId);
		if (!active || !allowed || !views.readable(request, file)) {
			throw AppException.notFound();
		}
		return new Content(storage.get(file.getObjectKey()), file.getMimeType());
	}

}
