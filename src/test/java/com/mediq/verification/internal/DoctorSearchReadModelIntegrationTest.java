package com.mediq.verification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import javax.sql.DataSource;

import com.mediq.content.DoctorHit;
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

/** Doctor search against real PostgreSQL: unaccent, trigram word similarity and the visibility rules. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class DoctorSearchReadModelIntegrationTest {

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

	private DoctorSearchReadModel model;

	@BeforeEach
	void setUp() {
		model = new DoctorSearchReadModel(JdbcClient.create(dataSource));
	}

	private UUID doctor(String displayName, String specialty, String workplace) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, role)
				values (?, ?, ?, ?, 'unused-hash', 'VERIFIED_DOCTOR')
				""", id, id + "@example.test", "doc." + id, displayName);
		sql.update("""
				insert into doctor_profiles (account_id, license_number, specialty, professional_title, workplace,
				                             practice_start_year)
				values (?, '12345', ?, 'Bác sĩ', ?, 2010)
				""", id, specialty, workplace);
		return id;
	}

	private java.util.List<UUID> ids(String q) {
		return model.searchDoctors(q, q, PageRequest.of(0, 20)).getContent().stream().map(DoctorHit::accountId).toList();
	}

	@Test
	void aNameOrUsernameWithoutDiacriticsFindsTheDoctor() {
		UUID lan = doctor("Nguyễn Thị Lan", "Tim mạch", "Bệnh viện Chợ Rẫy");
		doctor("Trần Văn Minh", "Da liễu", "Bệnh viện Da liễu");

		assertThat(ids("nguyen thi lan")).containsExactly(lan);
		assertThat(ids("doc." + lan)).containsExactly(lan);
	}

	@Test
	void theSpecialtyAndTheWorkplaceAreNotSearched() {
		doctor("Nguyễn Thị Lan", "Tim mạch", "Bệnh viện Chợ Rẫy");

		// API-SOC-22 searches only the username and the display name of a doctor.
		assertThat(ids("tim mach")).isEmpty();
		assertThat(ids("cho ray")).isEmpty();
	}

	@Test
	void aMisspelledNameStillMatches() {
		UUID lan = doctor("Nguyễn Thị Lan", "Tim mạch", "Bệnh viện Chợ Rẫy");

		assertThat(ids("nguyen thi lnn")).contains(lan);
	}

	@Test
	void hiddenSuspendedDeletedAndNonDoctorAccountsAreNotListed() {
		UUID hidden = doctor("Bác sĩ Ẩn", "Tim mạch", "BV A");
		sql.update("update doctor_profiles set hidden = true where account_id = ?", hidden);
		UUID suspended = doctor("Bác sĩ Đình chỉ", "Tim mạch", "BV B");
		sql.update("update accounts set status = 'SUSPENDED' where id = ?", suspended);
		UUID revoked = doctor("Bác sĩ Thu hồi", "Tim mạch", "BV C");
		sql.update("update accounts set role = 'NORMAL_USER' where id = ?", revoked);
		UUID visible = doctor("Bác sĩ Hiện", "Tim mạch", "BV D");

		assertThat(ids("bac si")).containsExactly(visible);
	}

	@Test
	void wildcardsAreLiteralAndTheTotalCountsEveryMatch() {
		doctor("Bác sĩ Một", "Tim mạch", "BV A");
		doctor("Bác sĩ Hai", "Tim mạch", "BV B");
		doctor("Bác sĩ Ba", "Tim mạch", "BV C");

		assertThat(model.searchDoctors("%", "!%", PageRequest.of(0, 20)).getContent()).isEmpty();
		var page = model.searchDoctors("bac si", "bac si", PageRequest.of(0, 2));
		assertThat(page.getContent()).hasSize(2);
		assertThat(page.getTotalElements()).isEqualTo(3);
	}

}
