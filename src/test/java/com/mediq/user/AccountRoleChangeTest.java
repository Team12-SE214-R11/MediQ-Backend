package com.mediq.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.mediq.security.Role;
import com.mediq.user.entity.Account;
import org.junit.jupiter.api.Test;

import org.springframework.test.util.ReflectionTestUtils;

/** A change of role does not end the sessions; the filter asks the client to refresh instead (BR-04, BR-05). */
class AccountRoleChangeTest {

	private static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");
	private static final Instant NOW = Instant.parse("2026-12-16T03:00:00.750Z");

	private static Account normalUser() {
		return Account.createNormalUser("a@example.test", "applicant", "Applicant", "hash", CREATED);
	}

	@Test
	void grantingAndTakingBackTheDoctorRoleKeepsTheSessions() {
		Account account = normalUser();

		assertThat(account.changeDoctorRole(Role.VERIFIED_DOCTOR, NOW)).isTrue();
		assertThat(account.getRole()).isEqualTo(Role.VERIFIED_DOCTOR);
		assertThat(account.changeDoctorRole(Role.NORMAL_USER, NOW.plusSeconds(3600))).isTrue();

		assertThat(account.getRole()).isEqualTo(Role.NORMAL_USER);
		assertThat(account.getTokenValidAfter()).isNull();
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
