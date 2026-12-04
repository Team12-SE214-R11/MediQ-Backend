package com.mediq.auth.internal;

import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.mediq.auth.AuthErrorCode;
import com.mediq.auth.dto.AssertionCredentialPayload;
import com.mediq.auth.dto.AttestationCredentialPayload;
import com.mediq.common.api.AppException;
import com.mediq.security.WebAuthnProperties;
import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.converter.exception.DataConversionException;
import com.webauthn4j.converter.util.CborConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.credential.CredentialRecord;
import com.webauthn4j.credential.CredentialRecordImpl;
import com.webauthn4j.data.AuthenticationData;
import com.webauthn4j.data.AuthenticationParameters;
import com.webauthn4j.data.AuthenticationRequest;
import com.webauthn4j.data.PublicKeyCredentialParameters;
import com.webauthn4j.data.PublicKeyCredentialType;
import com.webauthn4j.data.RegistrationData;
import com.webauthn4j.data.RegistrationParameters;
import com.webauthn4j.data.RegistrationRequest;
import com.webauthn4j.data.attestation.authenticator.AAGUID;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.authenticator.COSEKey;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.data.client.challenge.DefaultChallenge;
import com.webauthn4j.server.ServerProperty;
import com.webauthn4j.verifier.exception.VerificationException;

import org.springframework.stereotype.Component;

/**
 * WebAuthn4J implementation verifying W3C {@code create()} attestations and {@code get()} assertions against the
 * configured Relying Party ID and allowed browser origins (UC-AUTH-008.1, UC-AUTH-008.2).
 */
@Component
class WebAuthn4JPasskeyVerifier implements PasskeyCryptoVerifier {

	private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
	private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final List<PublicKeyCredentialParameters> SUPPORTED_CRED_PARAMS = List.of(
			new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.ES256),
			new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.RS256));

	private final WebAuthnProperties properties;
	private final ObjectConverter objectConverter;
	private final CborConverter cborConverter;
	private final WebAuthnManager webAuthnManager;

	WebAuthn4JPasskeyVerifier(WebAuthnProperties properties) {
		this.properties = properties;
		this.objectConverter = new ObjectConverter();
		this.cborConverter = this.objectConverter.getCborConverter();
		this.webAuthnManager = WebAuthnManager.createNonStrictWebAuthnManager(this.objectConverter);
	}

	/** Verifies attestation response and extracts the CBOR-encoded COSE public key and AAGUID. */
	@Override
	public VerifiedRegistration verifyRegistration(String challengeBase64Url, AttestationCredentialPayload credential) {
		try {
			byte[] clientDataJson = decodeUrl(credential.response().clientDataJSON());
			byte[] attestationObject = decodeUrl(credential.response().attestationObject());
			Set<String> transports = credential.response().transports() == null ? null
					: Set.copyOf(credential.response().transports());

			ServerProperty serverProperty = serverProperty(challengeBase64Url);
			RegistrationRequest request = new RegistrationRequest(attestationObject, clientDataJson, transports);
			RegistrationParameters parameters = new RegistrationParameters(serverProperty, SUPPORTED_CRED_PARAMS, true,
					true);

			RegistrationData data = webAuthnManager.verify(request, parameters);
			AttestedCredentialData attestedData = data.getAttestationObject()
				.getAuthenticatorData()
				.getAttestedCredentialData();
			if (attestedData == null || attestedData.getCOSEKey() == null) {
				throw new AppException(AuthErrorCode.PASSKEY_REGISTRATION_FAILED);
			}

			String verifiedCredentialId = URL_ENCODER.encodeToString(attestedData.getCredentialId());
			if (!credential.id().equals(verifiedCredentialId)) {
				throw new AppException(AuthErrorCode.PASSKEY_REGISTRATION_FAILED);
			}
			byte[] coseKeyBytes = cborConverter.writeValueAsBytes(attestedData.getCOSEKey());
			long signCount = data.getAttestationObject().getAuthenticatorData().getSignCount();
			String aaguid = attestedData.getAaguid() != null ? attestedData.getAaguid().toString() : null;

			return new VerifiedRegistration(verifiedCredentialId, URL_ENCODER.encodeToString(coseKeyBytes), signCount,
					aaguid);
		}
		catch (DataConversionException | VerificationException | IllegalArgumentException ex) {
			throw new AppException(AuthErrorCode.PASSKEY_REGISTRATION_FAILED);
		}
	}

	/** Verifies assertion signature against the stored COSE key, RP ID, origin, and sign count. */
	@Override
	public long verifyAuthentication(String challengeBase64Url, AssertionCredentialPayload credential,
			String storedPublicKeyBase64Url, long storedSignCount, String storedAaguid) {
		try {
			byte[] credIdBytes = decodeUrl(credential.rawId());
			byte[] clientDataJson = decodeUrl(credential.response().clientDataJSON());
			byte[] authenticatorData = decodeUrl(credential.response().authenticatorData());
			byte[] signature = decodeUrl(credential.response().signature());
			byte[] userHandle = credential.response().userHandle() != null
					? decodeUrl(credential.response().userHandle()) : null;

			COSEKey coseKey = cborConverter.readValue(decodeUrl(storedPublicKeyBase64Url), COSEKey.class);
			AAGUID aaguid = storedAaguid != null ? new AAGUID(storedAaguid) : AAGUID.ZERO;
			AttestedCredentialData attestedData = new AttestedCredentialData(aaguid, credIdBytes, coseKey);
			CredentialRecord record = new CredentialRecordImpl(null, null, null, null, storedSignCount, attestedData,
					null, null, null, Set.of());

			AuthenticationRequest request = new AuthenticationRequest(credIdBytes, userHandle, authenticatorData,
					clientDataJson, null, signature);
			AuthenticationParameters parameters = new AuthenticationParameters(serverProperty(challengeBase64Url), record,
					List.of(credIdBytes), true, true);

			AuthenticationData data = webAuthnManager.verify(request, parameters);
			return data.getAuthenticatorData().getSignCount();
		}
		catch (DataConversionException | VerificationException | IllegalArgumentException ex) {
			throw new AppException(AuthErrorCode.PASSKEY_AUTH_FAILED);
		}
	}

	/** Builds the expected WebAuthn {@link ServerProperty} from configured RP ID and origins. */
	private ServerProperty serverProperty(String challengeBase64Url) {
		Set<Origin> origins = properties.allowedOrigins()
			.stream()
			.map(Origin::new)
			.collect(Collectors.toUnmodifiableSet());
		return new ServerProperty(origins, properties.rpId(), new DefaultChallenge(decodeUrl(challengeBase64Url)));
	}

	private static byte[] decodeUrl(String value) {
		return URL_DECODER.decode(value);
	}

}
