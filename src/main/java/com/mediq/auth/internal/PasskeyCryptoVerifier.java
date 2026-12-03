package com.mediq.auth.internal;

import com.mediq.auth.dto.AssertionCredentialPayload;
import com.mediq.auth.dto.AttestationCredentialPayload;

/** Boundary around W3C WebAuthn attestation and assertion cryptographic verification. */
interface PasskeyCryptoVerifier {

	/** Verifies WebAuthn registration attestation and extracts the verified COSE public key and metadata. */
	VerifiedRegistration verifyRegistration(String challengeBase64Url, AttestationCredentialPayload credential);

	/** Verifies WebAuthn login assertion signature and returns the updated authenticator signature counter. */
	long verifyAuthentication(String challengeBase64Url, AssertionCredentialPayload credential,
			String storedPublicKeyBase64Url, long storedSignCount, String storedAaguid);

	/** Extracted credential material persisted after attestation verification. */
	record VerifiedRegistration(String credentialId, String publicKeyBase64Url, long signCount, String aaguid) {
	}

}
