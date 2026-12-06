package com.mediq.user;

import java.util.UUID;

/** Self-service account deletion (REQ-USR-004, UC-USR-004). */
public interface AccountDeletionService {

	/**
	 * API-USR-06: confirms the password, then in one transaction anonymises the account and lets every
	 * {@link AccountDeletionParticipant} clean its own data. After commit: revokes access tokens, purges the avatar
	 * and sends EM-03 to the old address (a failed email never undoes the deletion).
	 *
	 * @throws com.mediq.common.api.AppException {@code INVALID_PASSWORD} (403) when the confirmation password is wrong
	 */
	void deleteOwnAccount(UUID accountId, String password);

}
