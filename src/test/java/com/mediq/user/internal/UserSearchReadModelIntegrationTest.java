package com.mediq.user.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import com.mediq.user.UserHit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** User search against real PostgreSQL: unaccent, trigram word similarity and who is left out (API-SOC-22). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class UserSearchReadModelIntegrationTest {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private JdbcTemplate sql;

	@Autowired
	private DataSource dataSource;

	private UserSearchReadModel model;

	@BeforeEach
	void setUp() {
		model = new UserSearchReadModel(JdbcClient.create(dataSource));
	}

	private UUID account(String displayName, String role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, role)
				values (?, ?, ?, ?, 'unused-hash', ?)
				""", id, id + "@example.test", "user." + id, displayName, role);
		return id;
	}

	private void profile(UUID accountId, boolean hidden) {
		sql.update("""
				insert into doctor_profiles (account_id, license_number, specialty, professional_title, workplace,
				                             practice_start_year, hidden)
				values (?, '12345', 'Tim mạch', 'Bác sĩ', 'BV A', 2010, ?)
				""", accountId, hidden);
	}

	private List<UUID> ids(String q, boolean excludeDoctors) {
		return model.searchUsers(q, q, excludeDoctors, PageRequest.of(0, 20)).getContent().stream()
			.map(UserHit::accountId)
			.toList();
	}

	@Test
	void aNameOrUsernameWithoutDiacriticsFindsTheUser() {
		UUID minh = account("Trần Văn Minh", "NORMAL_USER");
		account("Lê Thị Hoa", "NORMAL_USER");

		assertThat(ids("tran van minh", false)).containsExactly(minh);
		assertThat(ids("user." + minh, false)).containsExactly(minh);
	}

	@Test
	void aMisspelledNameStillMatches() {
		UUID minh = account("Trần Văn Minh", "NORMAL_USER");

		assertThat(ids("tran van mihn", false)).contains(minh);
	}

	@Test
	void aSuspendedUserIsListedWithTheFlagButAnAdminAndADeletedAccountAreNot() {
		UUID active = account("Phạm Thanh Tùng", "NORMAL_USER");
		UUID suspended = account("Phạm Thanh Bình", "NORMAL_USER");
		sql.update("update accounts set status = 'SUSPENDED' where id = ?", suspended);
		UUID admin = account("Phạm Thanh Quản trị", "ADMIN");
		UUID deleted = account("Phạm Thanh Đã xóa", "NORMAL_USER");
		sql.update("""
				update accounts set status = 'DELETED', deleted_at = now(), email = null, password_hash = null,
				                    display_name = 'Deleted MediQ user'
				where id = ?
				""", deleted);

		var page = model.searchUsers("pham thanh", "pham thanh", false, PageRequest.of(0, 20));

		assertThat(page.getContent()).extracting(UserHit::accountId).containsExactlyInAnyOrder(active, suspended);
		assertThat(page.getContent()).filteredOn(hit -> hit.accountId().equals(suspended))
			.singleElement()
			.satisfies(hit -> assertThat(hit.suspended()).isTrue());
		assertThat(page.getContent()).filteredOn(hit -> hit.accountId().equals(active))
			.singleElement()
			.satisfies(hit -> assertThat(hit.suspended()).isFalse());
		assertThat(page.getContent()).extracting(UserHit::accountId).doesNotContain(admin, deleted);
	}

	@Test
	void aDoctorWhoHidTheProfileIsNotListedAndALiveOneIsOnlyLeftOutInAll() {
		UUID member = account("Đỗ Anh Một", "NORMAL_USER");
		UUID doctor = account("Đỗ Anh Hai", "VERIFIED_DOCTOR");
		profile(doctor, false);
		UUID hidden = account("Đỗ Anh Ba", "VERIFIED_DOCTOR");
		profile(hidden, true);
		UUID revoked = account("Đỗ Anh Tư", "NORMAL_USER");
		profile(revoked, false);

		// USERS lists every non-admin, so a visible doctor is a user too.
		assertThat(ids("do anh", false)).containsExactlyInAnyOrder(member, doctor, revoked);
		// ALL already lists the visible doctor as DOCTOR, so the user part leaves that doctor out.
		assertThat(ids("do anh", true)).containsExactlyInAnyOrder(member, revoked);
	}

	@Test
	void aSuspendedDoctorIsNotListedAsADoctorSoItStaysAUserEvenInAll() {
		UUID active = account("Lý Hoàng Một", "VERIFIED_DOCTOR");
		profile(active, false);
		UUID suspended = account("Lý Hoàng Hai", "VERIFIED_DOCTOR");
		profile(suspended, false);
		sql.update("update accounts set status = 'SUSPENDED' where id = ?", suspended);

		// DOCTORS lists only the ACTIVE one, so ALL must not drop the suspended doctor from the user part.
		assertThat(ids("ly hoang", true)).containsExactly(suspended);
		var page = model.searchUsers("ly hoang", "ly hoang", false, PageRequest.of(0, 20));
		assertThat(page.getContent()).extracting(UserHit::accountId).containsExactlyInAnyOrder(active, suspended);
		assertThat(page.getContent()).filteredOn(hit -> hit.accountId().equals(suspended))
			.singleElement()
			.satisfies(hit -> assertThat(hit.suspended()).isTrue());
	}

	@Test
	void wildcardsAreLiteralAndTheTotalCountsEveryMatch() {
		account("Vũ Văn Một", "NORMAL_USER");
		account("Vũ Văn Hai", "NORMAL_USER");
		account("Vũ Văn Ba", "NORMAL_USER");

		assertThat(model.searchUsers("%", "!%", false, PageRequest.of(0, 20)).getContent()).isEmpty();
		var page = model.searchUsers("vu van", "vu van", false, PageRequest.of(0, 2));
		assertThat(page.getContent()).hasSize(2);
		assertThat(page.getTotalElements()).isEqualTo(3);
	}

}
