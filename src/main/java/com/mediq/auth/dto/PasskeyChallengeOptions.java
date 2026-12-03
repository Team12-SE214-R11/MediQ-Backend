package com.mediq.auth.dto;

import java.util.List;

/**
 * Polymorphic WebAuthn creation/assertion options returned by {@code POST /api/v1/auth/passkey/challenge}
 * (API-AUTH-12).
 */
public sealed interface PasskeyChallengeOptions
		permits PasskeyChallengeOptions.LoginOptionsResponse, PasskeyChallengeOptions.RegisterOptionsResponse {

	record LoginOptionsResponse(PasskeyChallengePurpose purpose, LoginPublicKeyOptions publicKey)
			implements PasskeyChallengeOptions {
	}

	record LoginPublicKeyOptions(String challenge, String rpId, long timeout, String userVerification) {
	}

	record RegisterOptionsResponse(PasskeyChallengePurpose purpose, RegisterPublicKeyOptions publicKey)
			implements PasskeyChallengeOptions {
	}

	record RegisterPublicKeyOptions(String challenge, RelyingParty rp, UserEntity user,
			List<PublicKeyCredParam> pubKeyCredParams, long timeout, List<CredentialDescriptor> excludeCredentials,
			AuthenticatorSelection authenticatorSelection, String attestation) {
	}

	record RelyingParty(String id, String name) {
	}

	record UserEntity(String id, String name, String displayName) {
	}

	record PublicKeyCredParam(String type, int alg) {
	}

	record CredentialDescriptor(String type, String id) {
	}

	record AuthenticatorSelection(String residentKey, String userVerification) {
	}

}
