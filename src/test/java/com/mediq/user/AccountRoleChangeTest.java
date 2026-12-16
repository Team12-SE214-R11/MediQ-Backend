package com.mediq.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.mediq.security.Role;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.Test;

import org.springframework.test.util.ReflectionTestUtils;

/** The role is a JWT claim, so a real change of it must end the sessions that carry the old one (BR-04, BR-05). */
class AccountRoleChangeTest {

	private static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");
	private static final Instant NOW = Instant.parse("2026-12-16T03:00:00.750Z");
	/** The whole second before the change: see {@link Account#changeDoctorRole}. */
	private static final Instant CUTOFF = Instant.parse("2026-12-16T02:59:59Z");

	private static Account normalUser() {
		return Account.createNormalUser("a@example.test", "applicant", "Applicant", "hash", CREATED);
	}

	@Test
	void grantingTheDoctorRoleChangesItAndRevokesOlderTokens() {
		Account account = normalUser();

		assertThat(account.changeDoctorRole(Role.VERIFIED_DOCTOR, NOW)).isTrue();

		assertThat(account.getRole()).isEqualTo(Role.VERIFIED_DOCTOR);
		assertThat(account.getTokenValidAfter()).isEqualTo(CUTOFF);
	}

	@Test
	void takingTheDoctorRoleBackRevokesOlderTokensToo() {
		Account account = normalUser();
		account.changeDoctorRole(Role.VERIFIED_DOCTOR, NOW);
		Instant later = NOW.plusSeconds(3600);

		assertThat(account.changeDoctorRole(Role.NORMAL_USER, later)).isTrue();

		assertThat(account.getRole()).isEqualTo(Role.NORMAL_USER);
		assertThat(account.getTokenValidAfter()).isEqualTo(later.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(1));
	}

	@Test
	void aTokenIssuedInTheSecondAfterTheChangeIsNotRefusedButOneFromBeforeIs() {
		Account account = normalUser();
		account.changeDoctorRole(Role.VERIFIED_DOCTOR, NOW);

		// The filter refuses {@code iat <= tokenValidAfter}; iat has a resolution of one second.
		Instant sameSecondAsTheChange = Instant.parse("2026-12-16T03:00:00Z");
		Instant theSecondBefore = Instant.parse("2026-12-16T02:59:59Z");
		assertThat(sameSecondAsTheChange.isAfter(account.getTokenValidAfter())).isTrue();
		assertThat(theSecondBefore.isAfter(account.getTokenValidAfter())).isFalse();
	}

	@Test
	void aLaterCutoffOfAnotherEventIsNeverMovedBack() {
		Account account = normalUser();
		Instant passwordChange = NOW.plusSeconds(600);
		account.updatePasswordHash("hash2", passwordChange, false, true);

		account.changeDoctorRole(Role.VERIFIED_DOCTOR, NOW);

		assertThat(account.getTokenValidAfter()).isEqualTo(passwordChange);
	}

	@Test
	void settingTheSameRoleChangesNothingAndKeepsTheSessions() {
		Account account = normalUser();

		assertThat(account.changeDoctorRole(Role.NORMAL_USER, NOW)).isFalse();

		assertThat(account.getTokenValidAfter()).isNull();
	}

	@Test
	void theAdminRoleNeverChanges() {
		Account admin = normalUser();
		ReflectionTestUtils.setField(admin, "role", Role.ADMIN);

		assertThatThrownBy(() -> admin.changeDoctorRole(Role.NORMAL_USER, NOW)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> normalUser().changeDoctorRole(Role.ADMIN, NOW))
			.isInstanceOf(IllegalStateException.class);
		assertThat(admin.getRole()).isEqualTo(Role.ADMIN);
	}

}
