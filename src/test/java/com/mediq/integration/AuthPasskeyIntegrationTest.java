package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import com.mediq.auth.PasskeyRepository;
import com.mediq.auth.entity.Passkey;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.user.AccountRepository;
import com.mediq.user.entity.Account;
import com.webauthn4j.converter.AttestationObjectConverter;
import com.webauthn4j.converter.AuthenticatorDataConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.data.attestation.AttestationObject;
import com.webauthn4j.data.attestation.authenticator.AAGUID;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.authenticator.AuthenticatorData;
import com.webauthn4j.data.attestation.authenticator.EC2COSEKey;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement;
import com.webauthn4j.data.extension.authenticator.AuthenticationExtensionAuthenticatorOutput;
import com.webauthn4j.data.extension.authenticator.RegistrationExtensionAuthenticatorOutput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end integration test against real PostgreSQL, Redis, and WebAuthn4J verifying real ES256 attestation
 * registration, replay rejection, signed assertion login, rename/ownership isolation, 10-key trigger cap, and deletion.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthPasskeyIntegrationTest {

	private static final String ORIGIN = "http://localhost:5173";
	private static final String RP_ID = "localhost";
	private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private PasskeyRepository passkeyRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private JsonMapper jsonMapper;

	private UUID primaryAccountId;
	private UUID secondaryAccountId;

	@AfterEach
	void cleanUp() {
		deleteAccount(primaryAccountId);
		deleteAccount(secondaryAccountId);
		primaryAccountId = null;
		secondaryAccountId = null;
	}

	@Test
	void registerVerifyAssertionListRenameDeleteAndTenPasskeyLimitWorkEndToEnd() throws Exception {
		Account owner = createVerifiedUser("owner");
		primaryAccountId = owner.getId();
		Account stranger = createVerifiedUser("stranger");
		secondaryAccountId = stranger.getId();

		String ownerJwt = jwtTokenProvider.issueAccessToken(owner.getId(), Role.NORMAL_USER, "ACTIVE").token();
		String strangerJwt = jwtTokenProvider.issueAccessToken(stranger.getId(), Role.NORMAL_USER, "ACTIVE").token();

		// 1. Fetch REGISTER challenge
		MvcResult regChallengeResult = mvc.perform(post("/api/v1/auth/passkey/challenge")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "purpose": "REGISTER" }
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.purpose").value("REGISTER"))
			.andExpect(jsonPath("$.publicKey.excludeCredentials").isEmpty())
			.andReturn();
		String regChallenge = jsonMapper.readTree(regChallengeResult.getResponse().getContentAsString())
			.get("publicKey")
			.get("challenge")
			.asString();

		// 2. Build genuine ES256 WebAuthn attestation and register Passkey
		KeyPair keyPair = generateEcP256KeyPair();
		byte[] credIdBytes = "integration-cred-id-01".getBytes(StandardCharsets.UTF_8);
		String credId = URL_ENCODER.encodeToString(credIdBytes);
		String regClientData = buildClientDataJson("webauthn.create", regChallenge);
		String attestationObj = buildNoneAttestationObject(credIdBytes, (ECPublicKey) keyPair.getPublic(), 1L);

		MvcResult registerResult = mvc.perform(post("/api/v1/auth/passkey/register")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{
					  "challenge": "%s",
					  "credential": {
					    "id": "%s",
					    "rawId": "%s",
					    "type": "public-key",
					    "response": {
					      "clientDataJSON": "%s",
					      "attestationObject": "%s",
					      "transports": ["internal"]
					    }
					  },
					  "name": "YubiKey Dev"
					}
					""".formatted(regChallenge, credId, credId, regClientData, attestationObj)))
			.andExpect(status().isCreated())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.name").value("YubiKey Dev"))
			.andReturn();
		UUID passkeyId = UUID.fromString(
				jsonMapper.readTree(registerResult.getResponse().getContentAsString()).get("id").asString());

		// Reusing the registration challenge fails immediately.
		mvc.perform(post("/api/v1/auth/passkey/register").header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{
					  "challenge": "%s",
					  "credential": {
					    "id": "%s",
					    "rawId": "%s",
					    "type": "public-key",
					    "response": {
					      "clientDataJSON": "%s",
					      "attestationObject": "%s"
					    }
					  }
					}
					""".formatted(regChallenge, credId, credId, regClientData, attestationObj)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("CHALLENGE_INVALID"));

		// 3. Guest fetches LOGIN challenge and authenticates with real ECDSA assertion
		String loginChallenge = fetchLoginChallenge();
		String authClientData = buildClientDataJson("webauthn.get", loginChallenge);
		byte[] authDataBytes = buildAssertionAuthData(2L);
		String authDataB64 = URL_ENCODER.encodeToString(authDataBytes);
		String signatureB64 = signAssertion(keyPair, authDataBytes, authClientData);

		mvc.perform(post("/api/v1/auth/passkey/login").contentType(MediaType.APPLICATION_JSON).content("""
				{
				  "challenge": "%s",
				  "credential": {
				    "id": "%s",
				    "rawId": "%s",
				    "type": "public-key",
				    "response": {
				      "clientDataJSON": "%s",
				      "authenticatorData": "%s",
				      "signature": "%s",
				      "userHandle": null
				    }
				  }
				}
				""".formatted(loginChallenge, credId, credId, authClientData, authDataB64, signatureB64)))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refreshToken=")))
			.andExpect(jsonPath("$.accessToken").isNotEmpty())
			.andExpect(jsonPath("$.role").value("NORMAL_USER"));

		Passkey updatedPasskey = passkeyRepository.findById(passkeyId).orElseThrow();
		assertThat(updatedPasskey.getSignCount()).isEqualTo(2L);
		assertThat(updatedPasskey.getLastUsedAt()).isNotNull();

		// Tampered signature must fail with PASSKEY_AUTH_FAILED.
		String badLoginChallenge = fetchLoginChallenge();
		String badClientData = buildClientDataJson("webauthn.get", badLoginChallenge);
		byte[] badAuthData = buildAssertionAuthData(3L);
		mvc.perform(post("/api/v1/auth/passkey/login").contentType(MediaType.APPLICATION_JSON).content("""
				{
				  "challenge": "%s",
				  "credential": {
				    "id": "%s",
				    "rawId": "%s",
				    "type": "public-key",
				    "response": {
				      "clientDataJSON": "%s",
				      "authenticatorData": "%s",
				      "signature": "%s",
				      "userHandle": null
				    }
				  }
				}
				""".formatted(badLoginChallenge, credId, credId, badClientData, URL_ENCODER.encodeToString(badAuthData),
				signatureB64)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("PASSKEY_AUTH_FAILED"));

		// 4. List, rename, cross-user ownership check (404), and delete
		mvc.perform(get("/api/v1/auth/passkeys").header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data[0].id").value(passkeyId.toString()))
			.andExpect(jsonPath("$.data[0].lastUsedAt").isNotEmpty());

		mvc.perform(patch("/api/v1/auth/passkeys/" + passkeyId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + strangerJwt)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "name": "Hijacked" }
					"""))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));

		mvc.perform(patch("/api/v1/auth/passkeys/" + passkeyId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "name": "  Work MacBook  " }
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("Work MacBook"));

		// 5. Enforce 10-passkey limit
		for (int i = 2; i <= 10; i++) {
			passkeyRepository.saveAndFlush(Passkey.register(owner.getId(), "Key " + i,
					"extra-cred-" + owner.getId() + "-" + i, "dummy-pub-" + i, 0L, null, Instant.now()));
		}
		mvc.perform(post("/api/v1/auth/passkey/challenge")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{ "purpose": "REGISTER" }
					"""))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("PASSKEY_LIMIT_REACHED"));

		// Deleting one frees a slot and returns 204.
		mvc.perform(delete("/api/v1/auth/passkeys/" + passkeyId).header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNoContent());
		assertThat(passkeyRepository.countByAccountId(owner.getId())).isEqualTo(9L);
	}

	private String fetchLoginChallenge() throws Exception {
		MvcResult res = mvc.perform(post("/api/v1/auth/passkey/challenge").contentType(MediaType.APPLICATION_JSON).content("""
				{ "purpose": "LOGIN" }
				""")).andExpect(status().isOk()).andReturn();
		JsonNode tree = jsonMapper.readTree(res.getResponse().getContentAsString());
		return tree.get("publicKey").get("challenge").asString();
	}

	private Account createVerifiedUser(String prefix) {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		Account account = Account.createNormalUser("pk." + prefix + "." + suffix + "@example.test",
				"pk_" + prefix + "_" + suffix, "Passkey Tester", passwordEncoder.encode("MediQ2026!"), Instant.now());
		account.markEmailVerified();
		return accountRepository.saveAndFlush(account);
	}

	private void deleteAccount(UUID accountId) {
		if (accountId == null) {
			return;
		}
		jdbcTemplate.update("DELETE FROM passkeys WHERE account_id = ?", accountId);
		jdbcTemplate.update("DELETE FROM refresh_tokens WHERE account_id = ?", accountId);
		jdbcTemplate.execute("ALTER TABLE accounts DISABLE TRIGGER trg_accounts_guard");
		try {
			jdbcTemplate.update("DELETE FROM accounts WHERE id = ?", accountId);
		}
		finally {
			jdbcTemplate.execute("ALTER TABLE accounts ENABLE TRIGGER trg_accounts_guard");
		}
	}

	private static KeyPair generateEcP256KeyPair() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"));
		return generator.generateKeyPair();
	}

	private static String buildClientDataJson(String type, String challenge) {
		String json = """
				{"type":"%s","challenge":"%s","origin":"%s","crossOrigin":false}""".formatted(type, challenge, ORIGIN);
		return URL_ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
	}

	private static String buildNoneAttestationObject(byte[] credentialId, ECPublicKey publicKey, long signCount)
			throws Exception {
		byte[] rpIdHash = MessageDigest.getInstance("SHA-256").digest(RP_ID.getBytes(StandardCharsets.UTF_8));
		byte flags = (byte) (AuthenticatorData.BIT_UP | AuthenticatorData.BIT_UV | AuthenticatorData.BIT_AT);
		AttestedCredentialData attestedCredentialData = new AttestedCredentialData(AAGUID.ZERO, credentialId,
				EC2COSEKey.create(publicKey, COSEAlgorithmIdentifier.ES256));
		AuthenticatorData<RegistrationExtensionAuthenticatorOutput> authData = new AuthenticatorData<>(rpIdHash, flags,
				signCount, attestedCredentialData);
		AttestationObject attestationObject = new AttestationObject(authData, new NoneAttestationStatement());
		return new AttestationObjectConverter(new ObjectConverter()).convertToBase64urlString(attestationObject);
	}

	private static byte[] buildAssertionAuthData(long signCount) throws Exception {
		byte[] rpIdHash = MessageDigest.getInstance("SHA-256").digest(RP_ID.getBytes(StandardCharsets.UTF_8));
		byte flags = (byte) (AuthenticatorData.BIT_UP | AuthenticatorData.BIT_UV);
		AuthenticatorData<AuthenticationExtensionAuthenticatorOutput> authData = new AuthenticatorData<>(rpIdHash, flags,
				signCount);
		return new AuthenticatorDataConverter(new ObjectConverter()).convert(authData);
	}

	private static String signAssertion(KeyPair keyPair, byte[] authDataBytes, String clientDataJsonB64)
			throws Exception {
		byte[] clientDataHash = MessageDigest.getInstance("SHA-256")
			.digest(Base64.getUrlDecoder().decode(clientDataJsonB64));
		byte[] signedPayload = new byte[authDataBytes.length + clientDataHash.length];
		System.arraycopy(authDataBytes, 0, signedPayload, 0, authDataBytes.length);
		System.arraycopy(clientDataHash, 0, signedPayload, authDataBytes.length, clientDataHash.length);

		Signature signature = Signature.getInstance("SHA256withECDSA");
		signature.initSign(keyPair.getPrivate());
		signature.update(signedPayload);
		return URL_ENCODER.encodeToString(signature.sign());
	}

}
