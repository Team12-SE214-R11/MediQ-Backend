package com.mediq.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.AuthErrorCode;
import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.entity.Passkey;
import com.mediq.auth.PasskeyRepository;
import com.mediq.auth.WebAuthnChallengeStore;
import com.mediq.auth.dto.AssertionCredentialPayload;
import com.mediq.auth.dto.AssertionCredentialPayload.AssertionResponsePayload;
import com.mediq.auth.dto.AttestationCredentialPayload;
import com.mediq.auth.dto.AttestationCredentialPayload.AttestationResponsePayload;
import com.mediq.auth.dto.PasskeyChallengeOptions;
import com.mediq.auth.dto.PasskeyChallengePurpose;
import com.mediq.auth.dto.PasskeyLoginRequest;
import com.mediq.auth.dto.PasskeySummary;
import com.mediq.auth.dto.RegisterPasskeyRequest;
import com.mediq.auth.dto.RenamePasskeyRequest;
import com.mediq.auth.dto.SessionResponse;
import com.mediq.auth.internal.PasskeyCryptoVerifier.VerifiedRegistration;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.Role;
import com.mediq.security.WebAuthnProperties;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountCredentialView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PasskeyServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");

	@Mock
	private PasskeyRepository passkeyRepository;

	@Mock
	private WebAuthnChallengeStore challengeStore;

	@Mock
	private PasskeyCryptoVerifier cryptoVerifier;

	@Mock
	private UserAccountService userAccountService;

	@Mock
	private RefreshSessionService refreshSessionService;

	private PasskeyService passkeyService;

	@BeforeEach
	void setUp() {
		WebAuthnProperties props = new WebAuthnProperties("localhost", "MediQ", List.of("http://localhost:5173"));
		passkeyService = new PasskeyService(passkeyRepository, challengeStore, cryptoVerifier, userAccountService,
				refreshSessionService, props, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	void createChallengeEnforcesAuthRoleAndTenPasskeyLimitForRegister() {
		PasskeyChallengeOptions loginOptions = passkeyService.createChallenge(PasskeyChallengePurpose.LOGIN, null);
		assertThat(loginOptions).isInstanceOf(PasskeyChallengeOptions.LoginOptionsResponse.class);
		verify(challengeStore).saveChallenge(any(), eq(PasskeyChallengePurpose.LOGIN), eq(null), eq("localhost"),
				eq(Duration.ofMinutes(5)));

		assertThatThrownBy(() -> passkeyService.createChallenge(PasskeyChallengePurpose.REGISTER, null))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.UNAUTHENTICATED);

		UUID adminId = UUID.randomUUID();
		when(userAccountService.findCredentialsById(adminId)).thenReturn(Optional.of(activeAccount(adminId, Role.ADMIN)));
		assertThatThrownBy(() -> passkeyService.createChallenge(PasskeyChallengePurpose.REGISTER, adminId))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED);

		UUID userId = UUID.randomUUID();
		when(userAccountService.findCredentialsById(userId))
			.thenReturn(Optional.of(activeAccount(userId, Role.NORMAL_USER)));
		when(passkeyRepository.countByAccountId(userId)).thenReturn(10L);
		assertThatThrownBy(() -> passkeyService.createChallenge(PasskeyChallengePurpose.REGISTER, userId))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.PASSKEY_LIMIT_REACHED);
	}

	@Test
	void registerPasskeyAssignsDefaultNameAndTranslatesLimitTrigger() {
		UUID userId = UUID.randomUUID();
		when(userAccountService.findCredentialsById(userId))
			.thenReturn(Optional.of(activeAccount(userId, Role.VERIFIED_DOCTOR)));
		when(passkeyRepository.countByAccountId(userId)).thenReturn(0L);
		when(challengeStore.consumeChallenge(any(), eq(PasskeyChallengePurpose.REGISTER), eq(userId), eq("localhost")))
			.thenReturn(true);

		AttestationCredentialPayload credential = new AttestationCredentialPayload("cred-id", "cred-id", "public-key",
				new AttestationResponsePayload("client-json", "attest-obj", List.of("internal")), null);
		when(cryptoVerifier.verifyRegistration("challenge-1", credential))
			.thenReturn(new VerifiedRegistration("cred-id", "cose-pub", 0L, null));
		when(passkeyRepository.saveAndFlush(any(Passkey.class))).thenAnswer(inv -> {
			Passkey entity = inv.getArgument(0);
			ReflectionTestUtils.setField(entity, "id", UUID.randomUUID());
			return entity;
		});

		PasskeySummary summary = passkeyService.registerPasskey(userId,
				new RegisterPasskeyRequest("challenge-1", credential, null));
		assertThat(summary.name()).isEqualTo("Passkey 2026-12-03");

		when(passkeyRepository.saveAndFlush(any(Passkey.class)))
			.thenThrow(new DataIntegrityViolationException("trigger",
					new RuntimeException("PASSKEY_LIMIT_REACHED: account already has 10 passkeys")));
		assertThatThrownBy(() -> passkeyService.registerPasskey(userId,
				new RegisterPasskeyRequest("challenge-1", credential, "Mac")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(AuthErrorCode.PASSKEY_LIMIT_REACHED);
	}

	@Test
	void loginWithPasskeyRejectsAdminOrSuspendedAndIssuesSessionForActiveUser() {
		AssertionCredentialPayload assertion = new AssertionCredentialPayload("cred-1", "cred-1", "public-key",
				new AssertionResponsePayload("client", "auth", "sig", null), null);
		PasskeyLoginRequest request = new PasskeyLoginRequest("login-challenge", assertion);

		when(challengeStore.consumeChallenge(any(), eq(PasskeyChallengePurpose.LOGIN), eq(null), eq("localhost")))
			.thenReturn(true);

		UUID adminId = UUID.randomUUID();
		Passkey adminPasskey = Passkey.register(adminId, "Key", "cred-1", "cose", 1L, null, NOW.minusSeconds(60));
		when(passkeyRepository.findByCredentialId("cred-1")).thenReturn(Optional.of(adminPasskey));
		when(cryptoVerifier.verifyAuthentication("login-challenge", assertion, "cose", 1L, null)).thenReturn(2L);
		when(userAccountService.findCredentialsById(adminId))
			.thenReturn(Optional.of(activeAccount(adminId, Role.ADMIN)));

		assertThatThrownBy(() -> passkeyService.loginWithPasskey(request, ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED);
		verifyNoInteractions(refreshSessionService);

		UUID userId = UUID.randomUUID();
		AccountCredentialView activeUser = activeAccount(userId, Role.NORMAL_USER);
		Passkey userPasskey = Passkey.register(userId, "Phone", "cred-1", "cose", 1L, null, NOW.minusSeconds(60));
		when(passkeyRepository.findByCredentialId("cred-1")).thenReturn(Optional.of(userPasskey));
		when(userAccountService.findCredentialsById(userId)).thenReturn(Optional.of(activeUser));

		SessionTokenPair expected = new SessionTokenPair(new SessionResponse("at", "Bearer", 900L, Role.NORMAL_USER),
				"rt");
		when(refreshSessionService.issueNewSession(activeUser, ClientMetadata.empty())).thenReturn(expected);

		assertThat(passkeyService.loginWithPasskey(request, ClientMetadata.empty())).isEqualTo(expected);
		assertThat(userPasskey.getSignCount()).isEqualTo(2L);
		assertThat(userPasskey.getLastUsedAt()).isEqualTo(NOW);
	}

	@Test
	void renameAndDeleteEnforceOwnershipReturning404ForForeignPasskey() {
		UUID userId = UUID.randomUUID();
		UUID foreignPasskeyId = UUID.randomUUID();
		when(userAccountService.findCredentialsById(userId))
			.thenReturn(Optional.of(activeAccount(userId, Role.NORMAL_USER)));
		when(passkeyRepository.findByIdAndAccountId(foreignPasskeyId, userId)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> passkeyService.renamePasskey(userId, foreignPasskeyId, new RenamePasskeyRequest("New")))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.NOT_FOUND);

		assertThatThrownBy(() -> passkeyService.deletePasskey(userId, foreignPasskeyId))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.NOT_FOUND);
	}

	private static AccountCredentialView activeAccount(UUID id, Role role) {
		return new AccountCredentialView(id, "user@example.test", "user1", "User One", role, AccountStatus.ACTIVE, true,
				false, null, "hash", (short) 0, null, null, null);
	}

}
