package com.mediq.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.audit.AuditEntry;
import com.mediq.audit.AuditLogService;
import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.content.AuthorArticleCountLookup;
import com.mediq.security.Role;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserProfileService;
import com.mediq.user.dto.PublicProfile;
import com.mediq.verification.dto.DoctorProfileView;
import com.mediq.verification.dto.VisibilityResponse;
import com.mediq.verification.entity.DoctorProfile;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.internal.DoctorProfileServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class DoctorProfileServiceImplTest {

	private static final UUID DOCTOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID PROFILE_ID = UUID.fromString("80f35ec1-359c-42c8-a868-ceb8eaf973e5");
	private static final UUID BASIS_ID = UUID.fromString("d89a28bd-72ec-43ec-a874-fb068d9465cc");
	private static final Instant CONSENTED = Instant.parse("2026-11-20T10:00:00Z");
	private static final Instant NOW = Instant.parse("2026-12-10T08:00:00Z");

	@Mock
	private DoctorProfileRepository profiles;
	@Mock
	private DoctorVerificationRepository verifications;
	@Mock
	private UserAccountService userAccounts;
	@Mock
	private UserProfileService userProfiles;
	@Mock
	private AuthorArticleCountLookup articleCounts;
	@Mock
	private AuditLogService auditLog;

	private DoctorProfileServiceImpl service;

	@BeforeEach
	void setUp() {
		service = serviceWithConsentVersion("v1.0");
	}

	private DoctorProfileServiceImpl serviceWithConsentVersion(String version) {
		return new DoctorProfileServiceImpl(profiles, verifications, userAccounts, userProfiles, articleCounts,
				auditLog, Clock.fixed(NOW, ZoneOffset.UTC), version);
	}

	private void accountIs(Role role, AccountStatus status) {
		when(userAccounts.findActiveOrSuspendedById(DOCTOR)).thenReturn(Optional
			.of(new AccountAuthView(DOCTOR, "a@example.test", "bs_lan", "BS Lan", role, status, true, null, null)));
	}

	private DoctorVerification approvedRequestExists() {
		return requestExists(VerificationStatus.APPROVED);
	}

	private DoctorVerification requestExists(VerificationStatus status) {
		DoctorVerification basis = mock(DoctorVerification.class);
		lenient().when(basis.getId()).thenReturn(BASIS_ID);
		lenient().when(basis.getAccountId()).thenReturn(DOCTOR);
		lenient().when(basis.getStatus()).thenReturn(status);
		lenient().when(basis.getConsentVersion()).thenReturn("v1.0");
		lenient().when(basis.getConsentedAt()).thenReturn(CONSENTED);
		when(verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(eq(DOCTOR), any()))
			.thenReturn(Optional.of(basis));
		return basis;
	}

	private static DoctorProfile profile() {
		DoctorProfile profile = new DoctorProfile(DOCTOR, "12345", "Tim mạch", "Bác sĩ", "BV Chợ Rẫy", (short) 2010);
		ReflectionTestUtils.setField(profile, "id", PROFILE_ID);
		return profile;
	}

	private static DoctorProfile hiddenProfile() {
		DoctorProfile profile = profile();
		profile.setHidden(true);
		return profile;
	}

	@Test
	void aVerifiedDoctorHidesTheProfile() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = profile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		approvedRequestExists();

		VisibilityResponse response = service.setHidden(DOCTOR, true, null);

		assertThat(response.hidden()).isTrue();
		assertThat(profile.isHidden()).isTrue();
		verify(profiles).saveAndFlush(profile);
		verify(auditLog, never()).record(any(), any(), any(), any(), any());
	}

	@Test
	void theResponseCarriesTheConsentOfTheApprovedRequest() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));
		approvedRequestExists();

		VisibilityResponse response = service.setHidden(DOCTOR, false, null);

		assertThat(response.consentVersion()).isEqualTo("v1.0");
		assertThat(response.consentedAt()).isEqualTo(CONSENTED);
	}

	@Test
	void settingTheCurrentValueWritesNothing() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));
		approvedRequestExists();

		assertThat(service.setHidden(DOCTOR, false, null).hidden()).isFalse();

		verify(profiles, never()).saveAndFlush(any());
	}

	@Test
	void aRevokedDoctorKeepsControlOfTheProfile() {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);
		DoctorProfile profile = profile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		requestExists(VerificationStatus.REVOKED);

		assertThat(service.setHidden(DOCTOR, true, null).hidden()).isTrue();

		verify(profiles).saveAndFlush(profile);
	}

	@Test
	void aNormalUserWhoWasNeverApprovedIsRefused() {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.setHidden(DOCTOR, true, null)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
	}

	@Test
	void anAdminIsRefusedWithoutTouchingAProfile() {
		accountIs(Role.ADMIN, AccountStatus.ACTIVE);

		assertThatThrownBy(() -> service.setHidden(DOCTOR, true, null)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
		verify(profiles, never()).lockByAccountId(any());
	}

	@Test
	void aSuspendedDoctorIsRefused() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.SUSPENDED);

		assertThatThrownBy(() -> service.setHidden(DOCTOR, true, null)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
		verify(profiles, never()).lockByAccountId(any());
	}

	@Test
	void aDoctorWithoutAProfileGetsNotFound() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.setHidden(DOCTOR, true, null)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void aProfileWithoutAnApprovedRequestIsRefusedBeforeAnythingIsWritten() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = hiddenProfile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		when(verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(eq(DOCTOR), any()))
			.thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.setHidden(DOCTOR, false, true)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));

		assertThat(profile.isHidden()).isTrue();
		verify(profiles, never()).saveAndFlush(any());
		verifyNoInteractions(auditLog);
	}

	// ---- re-consent (DV-DEC-01) ----

	@Test
	void showingAgainAfterTheConsentVersionChangedNeedsConsentAndKeepsTheProfileHidden() {
		service = serviceWithConsentVersion("v1.1");
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = hiddenProfile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		approvedRequestExists();

		for (Boolean flag : new Boolean[] { null, false }) {
			assertThatThrownBy(() -> service.setHidden(DOCTOR, false, flag)).isInstanceOfSatisfying(
					AppException.class, ex -> {
						assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.CONSENT_REQUIRED);
						assertThat(ex.getDetails()).containsEntry("consentVersion", "v1.1");
					});
		}

		assertThat(profile.isHidden()).isTrue();
		verify(profiles, never()).saveAndFlush(any());
		verify(auditLog, never()).record(any(), any(), any(), any(), any());
	}

	@Test
	void showingAgainWithConsentStoresTheReceiptAndAnswersWithTheNewConsent() {
		service = serviceWithConsentVersion("v1.1");
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = hiddenProfile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		approvedRequestExists();

		VisibilityResponse response = service.setHidden(DOCTOR, false, true);

		assertThat(response.hidden()).isFalse();
		assertThat(response.consentVersion()).isEqualTo("v1.1");
		assertThat(response.consentedAt()).isEqualTo(NOW);
		assertThat(profile.isHidden()).isFalse();
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
		verify(auditLog).record(eq(DOCTOR), eq("DOCTOR_PROFILE_VISIBILITY_CHANGED"), eq("DOCTOR_PROFILE"),
				eq(PROFILE_ID), metadata.capture());
		assertThat(metadata.getValue()).containsOnly(Map.entry("hidden", false), Map.entry("consentVersion", "v1.1"),
				Map.entry("consentedAt", "2026-12-10T08:00:00Z"), Map.entry("verificationId", BASIS_ID.toString()));
		verify(profiles).saveAndFlush(profile);
	}

	@Test
	void aValidReceiptOfTheOwnerCountsAsConsentAndNoSecondReceiptIsWritten() {
		service = serviceWithConsentVersion("v1.1");
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = hiddenProfile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		DoctorVerification basis = approvedRequestExists();
		when(verifications.findById(BASIS_ID)).thenReturn(Optional.of(basis));
		when(auditLog.findRecent(eq(DOCTOR), eq("DOCTOR_PROFILE_VISIBILITY_CHANGED"), eq("DOCTOR_PROFILE"),
				eq(PROFILE_ID), anyLimit()))
			.thenReturn(List.of(new AuditEntry(receipt("v1.1", "2026-12-01T00:00:00Z", BASIS_ID.toString()),
					Instant.parse("2026-12-01T00:00:00Z"))));

		VisibilityResponse response = service.setHidden(DOCTOR, false, null);

		assertThat(response.hidden()).isFalse();
		assertThat(response.consentVersion()).isEqualTo("v1.1");
		assertThat(response.consentedAt()).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
		verify(auditLog, never()).record(any(), any(), any(), any(), any());
	}

	@Test
	void aReceiptThatIsMalformedForeignOrNotAShowIsIgnored() {
		service = serviceWithConsentVersion("v1.1");
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = hiddenProfile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		approvedRequestExists();
		UUID foreignRequest = UUID.randomUUID();
		DoctorVerification foreign = mock(DoctorVerification.class);
		when(foreign.getAccountId()).thenReturn(UUID.randomUUID());
		when(verifications.findById(foreignRequest)).thenReturn(Optional.of(foreign));
		Map<String, Object> hide = receipt("v1.1", "2026-12-01T00:00:00Z", BASIS_ID.toString());
		hide.put("hidden", true);
		Map<String, Object> wrongType = receipt("v1.1", "2026-12-01T00:00:00Z", BASIS_ID.toString());
		wrongType.put("consentVersion", 11);
		when(auditLog.findRecent(eq(DOCTOR), any(), any(), any(), anyLimit()))
			.thenReturn(List.of(
					new AuditEntry(receipt("v1.1", "not-a-date", BASIS_ID.toString()), NOW),
					new AuditEntry(receipt("v1.1", "2026-12-01T00:00:00Z", "not-a-uuid"), NOW),
					new AuditEntry(receipt("v1.1", "2026-12-01T00:00:00Z", foreignRequest.toString()), NOW),
					new AuditEntry(hide, NOW),
					new AuditEntry(wrongType, NOW),
					new AuditEntry(Map.of(), NOW)));

		assertThatThrownBy(() -> service.setHidden(DOCTOR, false, null)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(VerificationErrorCode.CONSENT_REQUIRED));
		assertThat(profile.isHidden()).isTrue();
	}

	@Test
	void hidingNeverNeedsConsent() {
		service = serviceWithConsentVersion("v1.1");
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = profile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));
		approvedRequestExists();

		assertThat(service.setHidden(DOCTOR, true, null).hidden()).isTrue();

		verify(auditLog, never()).record(any(), any(), any(), any(), any());
	}

	@Test
	void showingAProfileThatIsAlreadyShownNeedsNoConsentEvenWhenTheVersionChanged() {
		service = serviceWithConsentVersion("v1.1");
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));
		approvedRequestExists();

		assertThat(service.setHidden(DOCTOR, false, null).hidden()).isFalse();

		verify(profiles, never()).saveAndFlush(any());
		verify(auditLog, never()).record(any(), any(), any(), any(), any());
	}

	private static Map<String, Object> receipt(String version, String consentedAt, String verificationId) {
		Map<String, Object> metadata = new HashMap<>();
		metadata.put("hidden", false);
		metadata.put("consentVersion", version);
		metadata.put("consentedAt", consentedAt);
		metadata.put("verificationId", verificationId);
		return metadata;
	}

	private static int anyLimit() {
		return org.mockito.ArgumentMatchers.anyInt();
	}

	// ---- public profile (API-DV-11) ----

	private static final UUID VIEWER = UUID.fromString("0f0c2e6a-1d6d-4a0e-9a53-0d6b3c1d9e11");

	private void userExists() {
		when(userProfiles.getPublicProfile(DOCTOR)).thenReturn(new PublicProfile(DOCTOR, "bs_lan", "BS Lan",
				"https://media.test/a.webp", "Bác sĩ tim mạch", true, AccountStatus.ACTIVE, null));
	}

	@Test
	void anyMemberReadsTheApprovedProfileWithoutPrivateFields() {
		userExists();
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));
		approvedRequestExists();
		when(articleCounts.countActiveArticles(DOCTOR)).thenReturn(3L);

		DoctorProfileView view = service.getProfile(VIEWER, Role.NORMAL_USER, DOCTOR);

		assertThat(view.profileId()).isEqualTo(PROFILE_ID);
		assertThat(view.user().username()).isEqualTo("bs_lan");
		assertThat(view.user().verifiedDoctor()).isTrue();
		assertThat(view.professionalTitle()).isEqualTo("Bác sĩ");
		assertThat(view.specialty()).isEqualTo("Tim mạch");
		assertThat(view.workplace()).isEqualTo("BV Chợ Rẫy");
		assertThat(view.practiceStartYear()).isEqualTo(2010);
		assertThat(view.experienceYears()).isEqualTo(16);
		assertThat(view.licenseNumberMasked()).isEqualTo("*2345");
		assertThat(view.bio()).isEqualTo("Bác sĩ tim mạch");
		assertThat(view.activeArticleCount()).isEqualTo(3);
		assertThat(view.verificationStatus()).isEqualTo("APPROVED");
		assertThat(view.hidden()).isFalse();
		assertThat(view.revokedLabel()).isNull();
		// Only the owner receives the flag; anybody else is not even asked.
		assertThat(view.pendingUpdate()).isNull();
		verify(verifications, never()).existsByAccountIdAndTypeAndStatus(any(), any(), any());
	}

	@Test
	void requireViewableFollowsTheSameRuleAsTheProfile() {
		userExists();
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.of(hiddenProfile()));
		approvedRequestExists();

		assertThatThrownBy(() -> service.requireViewable(VIEWER, Role.NORMAL_USER, DOCTOR))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
		service.requireViewable(VIEWER, Role.ADMIN, DOCTOR);
		service.requireViewable(DOCTOR, Role.VERIFIED_DOCTOR, DOCTOR);
	}

	@Test
	void requireViewableIsNotFoundWithoutAProfile() {
		userExists();
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.requireViewable(VIEWER, Role.NORMAL_USER, DOCTOR))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void aHiddenProfileIsNotFoundForOthersButOpenToTheOwnerAndAnAdmin() {
		userExists();
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.of(hiddenProfile()));
		approvedRequestExists();

		assertThatThrownBy(() -> service.getProfile(VIEWER, Role.VERIFIED_DOCTOR, DOCTOR))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
		assertThat(service.getProfile(VIEWER, Role.ADMIN, DOCTOR).hidden()).isTrue();
		assertThat(service.getProfile(DOCTOR, Role.VERIFIED_DOCTOR, DOCTOR).hidden()).isTrue();
	}

	@Test
	void aRevokedDoctorHasTheLabelAndNoBadge() {
		when(userProfiles.getPublicProfile(DOCTOR)).thenReturn(new PublicProfile(DOCTOR, "bs_lan", "BS Lan", null,
				null, false, AccountStatus.ACTIVE, null));
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));
		requestExists(VerificationStatus.REVOKED);

		DoctorProfileView view = service.getProfile(VIEWER, Role.NORMAL_USER, DOCTOR);

		assertThat(view.verificationStatus()).isEqualTo("REVOKED");
		assertThat(view.revokedLabel()).isEqualTo("Không còn được xác minh");
		assertThat(view.user().verifiedDoctor()).isFalse();
		assertThat(view.bio()).isNull();
	}

	@Test
	void onlyTheOwnerSeesThatAnUpdateIsPending() {
		userExists();
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));
		approvedRequestExists();
		when(verifications.existsByAccountIdAndTypeAndStatus(DOCTOR, VerificationType.UPDATE,
				VerificationStatus.PENDING)).thenReturn(true);

		DoctorProfileView view = service.getProfile(DOCTOR, Role.VERIFIED_DOCTOR, DOCTOR);

		assertThat(view.pendingUpdate()).isTrue();
		// The pending UPDATE does not replace what was approved.
		assertThat(view.verificationStatus()).isEqualTo("APPROVED");
	}

	@Test
	void anAccountThatWasNeverApprovedIsNotFound() {
		userExists();
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.getProfile(VIEWER, Role.NORMAL_USER, DOCTOR))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void aProfileWithoutAnApprovedRequestIsNotFound() {
		userExists();
		when(profiles.findByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));
		when(verifications.findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(eq(DOCTOR), any()))
			.thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.getProfile(VIEWER, Role.NORMAL_USER, DOCTOR))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

	@Test
	void aMissingDeletedOrAdminAccountIsNotFound() {
		when(userProfiles.getPublicProfile(DOCTOR)).thenThrow(AppException.notFound());

		assertThatThrownBy(() -> service.getProfile(VIEWER, Role.NORMAL_USER, DOCTOR))
			.isInstanceOfSatisfying(AppException.class,
					ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
		verifyNoInteractions(profiles, articleCounts);
	}

}
