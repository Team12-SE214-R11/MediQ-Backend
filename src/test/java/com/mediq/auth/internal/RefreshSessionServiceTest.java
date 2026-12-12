package com.mediq.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.AuthService.ClientMetadata;
import com.mediq.auth.AuthService.SessionTokenPair;
import com.mediq.auth.RefreshTokenRepository;
import com.mediq.auth.entity.RefreshToken;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.JwtTokenProvider.IssuedAccessToken;
import com.mediq.security.JwtTokenProvider.IssuedRefreshToken;
import com.mediq.security.JwtTokenProvider.RefreshTokenClaims;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService.AccountCredentialView;
import com.mediq.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RefreshSessionServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-03T06:00:00Z");

	@Mock
	private RefreshTokenRepository refreshTokenRepository;

	@Mock
	private RefreshFamilyRevoker refreshFamilyRevoker;

	@Mock
	private UserAccountService userAccountService;

	@Mock
	private JwtTokenProvider jwtTokenProvider;

	private RefreshSessionService service;

	@BeforeEach
	void setUp() {
		service = new RefreshSessionService(refreshTokenRepository, refreshFamilyRevoker, userAccountService,
				jwtTokenProvider, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	void rotateSessionIssuesNewPairInSameFamilyAndRevokesPreviousToken() {
		UUID accountId = UUID.randomUUID();
		UUID familyId = UUID.randomUUID();
		UUID oldId = UUID.randomUUID();
		String oldRaw = "old-refresh-jwt";
		String oldHash = TokenHashUtils.sha256Hex(oldRaw);

		RefreshToken stored = RefreshToken.issue(accountId, familyId, oldHash, NOW.minusSeconds(60),
				NOW.plus(Duration.ofDays(7)), null, null);
		ReflectionTestUtils.setField(stored, "id", oldId);

		when(jwtTokenProvider.parseRefreshToken(oldRaw)).thenReturn(
				new RefreshTokenClaims(accountId, familyId, UUID.randomUUID().toString(), NOW.minusSeconds(60),
						NOW.plus(Duration.ofDays(7))));
		when(refreshTokenRepository.findByTokenHash(oldHash)).thenReturn(Optional.of(stored));
		when(userAccountService.findCredentialsById(accountId)).thenReturn(Optional.of(new AccountCredentialView(
				accountId, "u@example.test", "user1", "User", Role.NORMAL_USER, AccountStatus.ACTIVE, true, false,
				null, "hash", (short) 0, null, null, null)));
		when(refreshTokenRepository.markRevokedIfActive(oldId, NOW)).thenReturn(1);
		when(jwtTokenProvider.issueAccessToken(accountId, Role.NORMAL_USER, "ACTIVE"))
			.thenReturn(new IssuedAccessToken("new-access-jwt", "jti-1", accountId, Role.NORMAL_USER, "ACTIVE", NOW,
					NOW.plus(Duration.ofMinutes(15))));
		when(jwtTokenProvider.issueRefreshToken(accountId, familyId))
			.thenReturn(new IssuedRefreshToken("new-refresh-jwt", "jti-2", accountId, familyId, NOW,
					NOW.plus(Duration.ofDays(7))));

		SessionTokenPair result = service.rotateSession(oldRaw, new ClientMetadata("10.0.0.1", "Agent/1"));

		assertThat(result.response().accessToken()).isEqualTo("new-access-jwt");
		assertThat(result.response().expiresIn()).isEqualTo(900L);
		assertThat(result.refreshToken()).isEqualTo("new-refresh-jwt");

		ArgumentCaptor<RefreshToken> savedCaptor = ArgumentCaptor.forClass(RefreshToken.class);
		verify(refreshTokenRepository).save(savedCaptor.capture());
		assertThat(savedCaptor.getValue().getFamilyId()).isEqualTo(familyId);
		assertThat(savedCaptor.getValue().getTokenHash()).isEqualTo(TokenHashUtils.sha256Hex("new-refresh-jwt"));
		verifyNoInteractions(refreshFamilyRevoker);
	}

	@Test
	void rotateSessionRevokesEntireFamilyOnReuseOrSuspendedAccount() {
		UUID accountId = UUID.randomUUID();
		UUID familyId = UUID.randomUUID();
		String reusedRaw = "reused-refresh-jwt";
		String reusedHash = TokenHashUtils.sha256Hex(reusedRaw);

		RefreshToken revokedToken = RefreshToken.issue(accountId, familyId, reusedHash, NOW.minusSeconds(120),
				NOW.plus(Duration.ofDays(7)), null, null);
		ReflectionTestUtils.setField(revokedToken, "revokedAt", NOW.minusSeconds(30));

		when(jwtTokenProvider.parseRefreshToken(reusedRaw)).thenReturn(
				new RefreshTokenClaims(accountId, familyId, UUID.randomUUID().toString(), NOW.minusSeconds(120),
						NOW.plus(Duration.ofDays(7))));
		when(refreshTokenRepository.findByTokenHash(reusedHash)).thenReturn(Optional.of(revokedToken));

		assertThatThrownBy(() -> service.rotateSession(reusedRaw, ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.TOKEN_REVOKED);
		verify(refreshFamilyRevoker).revokeFamily(familyId, NOW);
		verify(refreshTokenRepository, never()).save(any());

		// Also reject missing cookie cleanly without touching JWT/DB.
		assertThatThrownBy(() -> service.rotateSession("   ", ClientMetadata.empty()))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.UNAUTHENTICATED);
	}

	@Test
	void refreshOfASuspendedAccountSaysSuspendedAndAnyOtherIneligibleAccountDoesNot() {
		UUID accountId = UUID.randomUUID();
		UUID familyId = UUID.randomUUID();
		String raw = "refresh-of-suspended";
		String hash = TokenHashUtils.sha256Hex(raw);
		RefreshToken stored = RefreshToken.issue(accountId, familyId, hash, NOW.minusSeconds(60),
				NOW.plus(Duration.ofDays(7)), null, null);
		when(jwtTokenProvider.parseRefreshToken(raw)).thenReturn(new RefreshTokenClaims(accountId, familyId,
				UUID.randomUUID().toString(), NOW.minusSeconds(60), NOW.plus(Duration.ofDays(7))));
		when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));
		Instant until = Instant.parse("2027-01-01T00:00:00Z");
		when(userAccountService.findCredentialsById(accountId)).thenReturn(Optional.of(account(accountId,
				AccountStatus.SUSPENDED, until)), Optional.of(account(accountId, AccountStatus.SUSPENDED, null)),
				Optional.of(account(accountId, AccountStatus.DELETED, null)));

		assertThatThrownBy(() -> service.rotateSession(raw, ClientMetadata.empty())).isInstanceOfSatisfying(
				AppException.class, ex -> {
					assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.TOKEN_REVOKED);
					assertThat(ex.getDetails()).containsEntry("reason", "ACCOUNT_SUSPENDED")
						.containsEntry("suspendedUntil", until);
				});
		assertThatThrownBy(() -> service.rotateSession(raw, ClientMetadata.empty())).isInstanceOfSatisfying(
				AppException.class, ex -> assertThat(ex.getDetails()).containsEntry("reason", "ACCOUNT_SUSPENDED")
					.containsEntry("suspendedUntil", null));
		assertThatThrownBy(() -> service.rotateSession(raw, ClientMetadata.empty())).isInstanceOfSatisfying(
				AppException.class, ex -> {
					assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.TOKEN_REVOKED);
					assertThat(ex.getDetails()).isNull();
				});
		verify(refreshFamilyRevoker, org.mockito.Mockito.times(3)).revokeFamily(familyId, NOW);
	}

	private static AccountCredentialView account(UUID id, AccountStatus status, Instant suspendedUntil) {
		return new AccountCredentialView(id, "u@example.test", "user1", "User", Role.NORMAL_USER, status, true, false,
				null, "hash", (short) 0, null, suspendedUntil, null);
	}

	@Test
	void logoutSessionRejectsCrossAccountRefreshTokenWithoutRevokingAnyToken() {
		UUID accessAccountId = UUID.randomUUID();
		UUID otherAccountId = UUID.randomUUID();
		UUID familyId = UUID.randomUUID();
		String foreignToken = "foreign-refresh-jwt";

		when(jwtTokenProvider.parseRefreshToken(foreignToken)).thenReturn(
				new RefreshTokenClaims(otherAccountId, familyId, UUID.randomUUID().toString(), NOW.minusSeconds(60),
						NOW.plus(Duration.ofDays(7))));

		assertThatThrownBy(() -> service.logoutSession(accessAccountId, foreignToken))
			.isInstanceOf(AppException.class)
			.extracting("errorCode")
			.isEqualTo(CommonErrorCode.TOKEN_INVALID);
		verify(refreshTokenRepository, never()).markRevokedIfActive(any(), any());
	}

}
