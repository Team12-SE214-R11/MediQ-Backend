package com.mediq.verification;

/**
 * Public service contract of the {@code verification} module for purging expired or deleted-account doctor license
 * files from private object storage (BR-28, BR-33, DB-05 §4.4).
 */
public interface LicensePurgeService {

	/**
	 * Claims up to {@code batchSize} due verification records, deletes their unpurged private objects from MinIO
	 * outside database transactions, and marks successfully removed {@code license_files} rows as purged.
	 *
	 * @param batchSize maximum number of verification records to claim per run
	 * @return number of license files marked purged
	 */
	int purgeExpiredLicenseFiles(int batchSize);

}
