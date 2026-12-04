package com.mediq.auth.dto;

/** Supported actions for {@code PUT /api/v1/auth/2fa} (API-AUTH-09, UC-AUTH-007.1). */
public enum TwoFactorAction {

	SETUP,
	ENABLE,
	DISABLE

}
