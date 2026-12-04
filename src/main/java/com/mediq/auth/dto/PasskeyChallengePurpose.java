package com.mediq.auth.dto;

/** Purpose of a single-use WebAuthn challenge issued by {@code POST /api/v1/auth/passkey/challenge}. */
public enum PasskeyChallengePurpose {

	LOGIN,
	REGISTER

}
