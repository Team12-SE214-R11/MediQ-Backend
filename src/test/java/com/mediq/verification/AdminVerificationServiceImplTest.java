package com.mediq.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.AuthorLookup;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.verification.dto.ReviewDecision;
import com.mediq.verification.entity.DoctorProfile;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.VerificationHistoryEntry;
import com.mediq.verification.internal.AdminVerificationServiceImpl;
import com.mediq.verification.internal.LicenseFileViews;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AdminVerificationServiceImplTest {

	private static final UUID ADMIN = UUID.randomUUID();
	private static final UUID ACCOUNT = UUID.randomUUID();
	private static final UUID REQUEST = UUID.randomUUID();
	private static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");

	@Mock
	private DoctorVerificationRepository verifications;
	@Mock
	private VerificationHistoryRepository history;
	@Mock
	private DoctorProfileRepository profiles;
	@Mock
	private UserAccountService userAccounts;
	@Mock
	private AuthorLookup authorLookup;
	@Mock
	private AuditLogService auditLog;
	@Mock
	private LicenseFileViews fileViews;

	private AdminVerificationServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new AdminVerificationServiceImpl(verifications, history, profiles, userAccounts, authorLookup,
				auditLog, fileViews, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	private DoctorVerification pending(Role role, AccountStatus status) {
		DoctorVerification v = new DoctorVerification(ACCOUNT, VerificationType.NEW, "012345", "Tim mạch", "BS",
				"BV", (short) 2016, NOW, "v1.0");
		ReflectionTestUtils.setField(v, "id", REQUEST);
		when(verifications.findAccountIdById(REQUEST)).thenReturn(Optional.of(ACCOUNT));
		when(userAccounts.lockActiveOrSuspendedById(ACCOUNT)).thenReturn(Optional
			.of(new AccountAuthView(ACCOUNT, "a@example.test", "user", "User", role, status, true, null, null)));
		when(verifications.lockById(REQUEST)).thenReturn(Optional.of(v));
		return v;
	}

	private void historyIsSaved() {
		when(history.saveAndFlush(any(VerificationHistoryEntry.class))).thenAnswer(i -> {
			VerificationHistoryEntry entry = i.getArgument(0);
			ReflectionTestUtils.setField(entry, "id", UUID.randomUUID());
			return entry;
		});
	}

	@Test
	void approvingGrantsTheRoleAndCreatesTheProfile() {
		DoctorVerification v = pending(Role.NORMAL_USER, AccountStatus.ACTIVE);
		historyIsSaved();
		when(profiles.lockByAccountId(ACCOUNT)).thenReturn(Optional.empty());

		ReviewDecision decision = service.approve(ADMIN, REQUEST, "127.0.0.1");

		assertThat(decision.applicantRole()).isEqualTo(Role.VERIFIED_DOCTOR);
		assertThat(v.getStatus()).isEqualTo(VerificationStatus.APPROVED);
		verify(userAccounts).changeDoctorRole(ACCOUNT, Role.VERIFIED_DOCTOR);
		verify(profiles).save(any(DoctorProfile.class));
		verify(auditLog).record(any(), any(), any(), any(), any(), any());
	}

	@Test
	void aSuspendedApplicantIsNotApproved() {
		pending(Role.NORMAL_USER, AccountStatus.SUSPENDED);

		assertThatThrownBy(() -> service.approve(ADMIN, REQUEST, "127.0.0.1")).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.APPLICANT_SUSPENDED));
		verifyNoInteractions(history, auditLog);
	}

	@Test
	void aSecondDecisionIsRefused() {
		DoctorVerification v = pending(Role.NORMAL_USER, AccountStatus.ACTIVE);
		v.approve(NOW);

		assertThatThrownBy(() -> service.reject(ADMIN, REQUEST, "lý do", "127.0.0.1")).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.INVALID_VERIFICATION_STATE));
		verify(userAccounts, never()).changeDoctorRole(any(), any());
	}

	@Test
	void revokingRemovesTheRole() {
		DoctorVerification v = pending(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		v.approve(NOW);
		historyIsSaved();
		when(verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(any(), any()))
			.thenReturn(Optional.of(v));
		when(verifications.findByAccountIdAndStatus(ACCOUNT, VerificationStatus.PENDING))
			.thenReturn(Optional.empty());

		ReviewDecision decision = service.revoke(ADMIN, REQUEST, "gian lận", "127.0.0.1");

		assertThat(decision.status()).isEqualTo(VerificationStatus.REVOKED);
		assertThat(decision.cancelledRequestId()).isNull();
		verify(userAccounts).changeDoctorRole(ACCOUNT, Role.NORMAL_USER);
	}

	@Test
	void anExpiredRequestCannotBeReopened() {
		DoctorVerification v = pending(Role.NORMAL_USER, AccountStatus.ACTIVE);
		v.reject("mờ", NOW);
		ReflectionTestUtils.setField(v, "licenseFilesPurgeAt", NOW);

		assertThatThrownBy(() -> service.reopen(ADMIN, REQUEST, "127.0.0.1")).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.CERTIFICATE_PURGED));
	}

	@Test
	void rejectingKeepsTheRoleAndStoresTheReason() {
		DoctorVerification v = pending(Role.NORMAL_USER, AccountStatus.ACTIVE);
		historyIsSaved();

		ReviewDecision decision = service.reject(ADMIN, REQUEST, "Ảnh bị mờ", "127.0.0.1");

		assertThat(decision.status()).isEqualTo(VerificationStatus.REJECTED);
		assertThat(decision.reason()).isEqualTo("Ảnh bị mờ");
		assertThat(v.getRejectionReason()).isEqualTo("Ảnh bị mờ");
		verify(userAccounts, never()).changeDoctorRole(any(), any());
		verify(profiles, never()).save(any(DoctorProfile.class));
		verify(auditLog).record(any(), any(), any(), any(), any(), any());
	}

	@Test
	void revokingAnOlderApprovalIsRefused() {
		DoctorVerification v = pending(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		v.approve(NOW);
		DoctorVerification newer = new DoctorVerification(ACCOUNT, VerificationType.UPDATE, "012345", "Tim mạch", "BS",
				"BV", (short) 2016, NOW, "v1.0");
		ReflectionTestUtils.setField(newer, "id", UUID.randomUUID());
		when(verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(any(), any()))
			.thenReturn(Optional.of(newer));

		assertThatThrownBy(() -> service.revoke(ADMIN, REQUEST, "gian lận", "127.0.0.1"))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.INVALID_VERIFICATION_STATE));
		verify(userAccounts, never()).changeDoctorRole(any(), any());
		verifyNoInteractions(history, auditLog);
	}

	@Test
	void revokingWhenTheRoleIsAlreadyGoneIsRefused() {
		DoctorVerification v = pending(Role.NORMAL_USER, AccountStatus.ACTIVE);
		v.approve(NOW);
		when(verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(any(), any()))
			.thenReturn(Optional.of(v));

		assertThatThrownBy(() -> service.revoke(ADMIN, REQUEST, "gian lận", "127.0.0.1"))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.INVALID_VERIFICATION_STATE));
		verify(userAccounts, never()).changeDoctorRole(any(), any());
	}

	@Test
	void revokingCancelsThePendingUpdateWithoutAnActor() {
		DoctorVerification v = pending(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		v.approve(NOW);
		historyIsSaved();
		DoctorVerification update = new DoctorVerification(ACCOUNT, VerificationType.UPDATE, "012345", "Nhi", "BS",
				"BV", (short) 2016, NOW, "v1.0");
		UUID updateId = UUID.randomUUID();
		ReflectionTestUtils.setField(update, "id", updateId);
		when(verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(any(), any()))
			.thenReturn(Optional.of(v));
		when(verifications.findByAccountIdAndStatus(ACCOUNT, VerificationStatus.PENDING))
			.thenReturn(Optional.of(update));

		ReviewDecision decision = service.revoke(ADMIN, REQUEST, "gian lận", "127.0.0.1");

		assertThat(decision.cancelledRequestId()).isEqualTo(updateId);
		assertThat(update.getStatus()).isEqualTo(VerificationStatus.CANCELLED);
		org.mockito.ArgumentCaptor<VerificationHistoryEntry> saved = org.mockito.ArgumentCaptor
			.forClass(VerificationHistoryEntry.class);
		verify(history).save(saved.capture());
		assertThat(saved.getValue().getAction()).isEqualTo(HistoryAction.CANCELLED);
		assertThat(saved.getValue().getActorId()).isNull();
	}

	@Test
	void reopeningARejectedRequestMakesItPendingAgain() {
		DoctorVerification v = pending(Role.NORMAL_USER, AccountStatus.ACTIVE);
		v.reject("mờ", NOW);
		historyIsSaved();

		var result = service.reopen(ADMIN, REQUEST, "127.0.0.1");

		assertThat(result.status()).isEqualTo(VerificationStatus.PENDING);
		assertThat(v.getRejectionReason()).isNull();
		assertThat(v.getDecidedAt()).isNull();
	}

	@Test
	void reopeningIsRefusedWhileAnotherRequestIsPending() {
		DoctorVerification v = pending(Role.NORMAL_USER, AccountStatus.ACTIVE);
		v.reject("mờ", NOW);
		when(verifications.existsByAccountIdAndStatus(ACCOUNT, VerificationStatus.PENDING)).thenReturn(true);

		assertThatThrownBy(() -> service.reopen(ADMIN, REQUEST, "127.0.0.1")).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.VERIFICATION_ALREADY_PENDING));
		assertThat(v.getStatus()).isEqualTo(VerificationStatus.REJECTED);
	}

	@Test
	void anUnknownRequestIsNotFound() {
		UUID missing = UUID.randomUUID();
		when(verifications.findAccountIdById(missing)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.approve(ADMIN, missing, "127.0.0.1")).isInstanceOf(AppException.class);
		verifyNoInteractions(userAccounts, history, auditLog);
	}

}
