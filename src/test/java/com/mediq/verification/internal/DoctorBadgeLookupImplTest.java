package com.mediq.verification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.user.DoctorBadgeLookup.DoctorBadge;
import com.mediq.verification.DoctorProfileRepository;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.entity.DoctorProfile;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DoctorBadgeLookupImplTest {

	private static final UUID ID = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@Mock
	private DoctorProfileRepository profiles;
	@Mock
	private DoctorVerificationRepository verifications;

	private DoctorBadgeLookupImpl lookup;

	@BeforeEach
	void setUp() {
		lookup = new DoctorBadgeLookupImpl(profiles, verifications);
		lenient().when(profiles.findByAccountId(ID)).thenReturn(Optional.empty());
	}

	private void profile(boolean hidden) {
		DoctorProfile p = mock(DoctorProfile.class);
		when(p.isHidden()).thenReturn(hidden);
		when(profiles.findByAccountId(ID)).thenReturn(Optional.of(p));
	}

	private void approved(boolean approved) {
		lenient().when(verifications.existsByAccountIdAndStatus(ID, VerificationStatus.APPROVED)).thenReturn(approved);
	}

	@Test
	void publicProfileOfVerifiedDoctorHasBadgeAndUrl() {
		approved(true);
		profile(false);
		assertThat(lookup.badgeOf(ID, Role.VERIFIED_DOCTOR)).isEqualTo(new DoctorBadge(true, "/doctors/" + ID));
	}

	@Test
	void hiddenProfileKeepsBadgeButHasNoUrl() {
		approved(true);
		profile(true);
		assertThat(lookup.badgeOf(ID, Role.VERIFIED_DOCTOR)).isEqualTo(new DoctorBadge(true, null));
	}

	@Test
	void normalUserHasNeither() {
		approved(false);
		assertThat(lookup.badgeOf(ID, Role.NORMAL_USER)).isEqualTo(new DoctorBadge(false, null));
	}

	@Test
	void revokedDoctorWithPublicProfileHasUrlButNoBadge() {
		approved(false);
		profile(false);
		assertThat(lookup.badgeOf(ID, Role.NORMAL_USER)).isEqualTo(new DoctorBadge(false, "/doctors/" + ID));
	}

}
