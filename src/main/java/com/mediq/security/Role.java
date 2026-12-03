package com.mediq.security;

/**
 * Account RBAC roles defined in SRS 1.3 and enforced on protected endpoints (NFR-05.4).
 */
public enum Role {

	NORMAL_USER, VERIFIED_DOCTOR, ADMIN;

	public String authority() {
		return "ROLE_" + name();
	}

}
