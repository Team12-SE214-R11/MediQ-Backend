package com.mediq.verification;

import java.util.UUID;

import com.mediq.security.Role;

/** The only read path of the private evidence files. */
public interface LicenseFileService {

	/**
	 * @throws com.mediq.common.api.AppException 404 {@code NOT_FOUND} when the signature is wrong or expired, the
	 *         viewer is neither the owner nor an Admin, or the file may no longer be read
	 */
	Content read(UUID viewerId, Role viewerRole, UUID fileId, long expires, String signature);

	record Content(byte[] bytes, String mimeType) {
	}

}
