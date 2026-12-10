package com.mediq.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.security.Role;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountAuthView;
import com.mediq.verification.dto.VisibilityResponse;
import com.mediq.verification.entity.DoctorProfile;
import com.mediq.verification.internal.DoctorProfileServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DoctorProfileServiceImplTest {

	private static final UUID DOCTOR = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@Mock
	private DoctorProfileRepository profiles;
	@Mock
	private UserAccountService userAccounts;

	private DoctorProfileServiceImpl service;

	@BeforeEach
	void setUp() {
		service = new DoctorProfileServiceImpl(profiles, userAccounts);
	}

	private void accountIs(Role role, AccountStatus status) {
		when(userAccounts.findActiveOrSuspendedById(DOCTOR)).thenReturn(Optional
			.of(new AccountAuthView(DOCTOR, "a@example.test", "bs_lan", "BS Lan", role, status, true, null, null)));
	}

	private static DoctorProfile profile() {
		return new DoctorProfile(DOCTOR, "12345", "Tim mạch", "Bác sĩ", "BV Chợ Rẫy", (short) 2010);
	}

	@Test
	void aVerifiedDoctorHidesTheProfile() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		DoctorProfile profile = profile();
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile));

		VisibilityResponse response = service.setHidden(DOCTOR, true);

		assertThat(response.hidden()).isTrue();
		assertThat(profile.isHidden()).isTrue();
		verify(profiles).saveAndFlush(profile);
	}

	@Test
	void settingTheCurrentValueWritesNothing() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.of(profile()));

		assertThat(service.setHidden(DOCTOR, false).hidden()).isFalse();

		verify(profiles, never()).saveAndFlush(any());
	}

	@Test
	void aRevokedDoctorWithAStillValidTokenIsRefused() {
		accountIs(Role.NORMAL_USER, AccountStatus.ACTIVE);

		assertThatThrownBy(() -> service.setHidden(DOCTOR, true)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
		verify(profiles, never()).lockByAccountId(any());
	}

	@Test
	void aSuspendedDoctorIsRefused() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.SUSPENDED);

		assertThatThrownBy(() -> service.setHidden(DOCTOR, true)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.ROLE_NOT_ALLOWED));
	}

	@Test
	void aDoctorWithoutAProfileGetsNotFound() {
		accountIs(Role.VERIFIED_DOCTOR, AccountStatus.ACTIVE);
		when(profiles.lockByAccountId(DOCTOR)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.setHidden(DOCTOR, true)).isInstanceOfSatisfying(AppException.class,
				ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
	}

}
