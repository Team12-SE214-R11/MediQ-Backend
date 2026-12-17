package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.HistoryAction;
import com.mediq.verification.LicenseFileRepository;
import com.mediq.verification.LicenseStorage;
import com.mediq.verification.VerificationHistoryRepository;
import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;
import com.mediq.verification.entity.DoctorVerification;
import com.mediq.verification.entity.LicenseFile;
import com.mediq.verification.entity.VerificationHistoryEntry;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

/** Admin decision through HTTP, then what the applicant sees (API-DV-08..12, FR-09, BR-04, BR-05). */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Testcontainers
class AdminVerificationFlowIntegrationTest {

	private static final String LIST = "/api/v1/admin/verification-requests";
	private static final String API = LIST + "/";

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate sql;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private JwtTokenProvider tokens;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private StringRedisTemplate redis;
	@Autowired
	private DoctorVerificationRepository verifications;
	@Autowired
	private VerificationHistoryRepository history;
	@Autowired
	private LicenseFileRepository licenseFiles;
	/** The private bucket is not part of this test; the download path reads the evidence through it. */
	@MockitoBean
	private LicenseStorage licenseStorage;

	private UUID applicant;
	private UUID admin;
	private UUID requestId;

	@BeforeEach
	void setUp() {
		applicant = account(Role.NORMAL_USER);
		admin = sql.queryForList("select id from accounts where role = 'ADMIN'", UUID.class)
			.stream().findFirst().orElseGet(() -> account(Role.ADMIN));
		requestId = submit(VerificationType.NEW, "2026-12-01T00:00:00Z");
	}

	@Test
	void approvalGrantsTheRoleRecordsTheEventAndNotifiesTheApplicant() throws Exception {
		mvc.perform(post(API + "{id}/approve", requestId).with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("APPROVED"))
			.andExpect(jsonPath("$.applicantRole").value("VERIFIED_DOCTOR"));

		assertThat(sql.queryForObject("select role from accounts where id = ?", String.class, applicant))
			.isEqualTo("VERIFIED_DOCTOR");
		assertThat(sql.queryForObject("select count(*) from doctor_profiles where account_id = ?", Integer.class,
				applicant)).isEqualTo(1);
		// Every row of this test shares one transaction timestamp, so the order of the events is not asserted.
		assertThat(actions()).containsExactlyInAnyOrder("SUBMITTED", "APPROVED");
		assertThat(sql.queryForObject("select count(*) from audit_logs where action = 'VERIFICATION_APPROVED' "
				+ "and target_id = ?", Integer.class, requestId)).isEqualTo(1);
		assertThatApplicantSees(Role.VERIFIED_DOCTOR, "VERIFICATION_APPROVED");

		mvc.perform(post(API + "{id}/approve", requestId).with(as(admin, Role.ADMIN)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_STATE"))
			.andExpect(jsonPath("$.details.currentStatus").value("APPROVED"));
	}

	@Test
	void rejectionNeedsAReasonThenReopenAndRevokeFollowTheirStateRules() throws Exception {
		mvc.perform(post(API + "{id}/reject", requestId).with(as(admin, Role.ADMIN))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"   \"}"))
			.andExpect(status().isUnprocessableEntity());
		assertThat(actions()).containsExactly("SUBMITTED");

		mvc.perform(post(API + "{id}/reject", requestId).with(as(admin, Role.ADMIN))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Ảnh không rõ\"}"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
		assertThat(sql.queryForObject("select role from accounts where id = ?", String.class, applicant))
			.isEqualTo("NORMAL_USER");
		assertThatApplicantSees(Role.NORMAL_USER, "VERIFICATION_REJECTED");

		// Not approved yet, so there is nothing to revoke.
		mvc.perform(post(API + "{id}/revoke", requestId).with(as(admin, Role.ADMIN))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_STATE"));

		// Reopening is not a decision, so it sends no second notification.
		mvc.perform(post(API + "{id}/reopen", requestId).with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ?", Integer.class,
				requestId)).isEqualTo(1);

		mvc.perform(post(API + "{id}/approve", requestId).with(as(admin, Role.ADMIN))).andExpect(status().isOk());
		UUID pendingUpdate = submit(VerificationType.UPDATE, "2026-12-10T00:00:00Z");

		mvc.perform(post(API + "{id}/revoke", requestId).with(as(admin, Role.ADMIN))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Giả mạo\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REVOKED"))
			.andExpect(jsonPath("$.applicantRole").value("NORMAL_USER"))
			.andExpect(jsonPath("$.cancelledRequestId").value(pendingUpdate.toString()));
		entityManager.flush(); // JDBC reads below must see what Hibernate has not written yet
		assertThat(sql.queryForObject("select role from accounts where id = ?", String.class, applicant))
			.isEqualTo("NORMAL_USER");
		assertThat(sql.queryForObject("select status from doctor_verifications where id = ?", String.class,
				pendingUpdate)).isEqualTo("CANCELLED");
		assertThatApplicantSees(Role.NORMAL_USER, "VERIFICATION_REVOKED");
	}

	@Test
	void onlyAnAdminMayDecide() throws Exception {
		mvc.perform(post(API + "{id}/approve", requestId).with(as(applicant, Role.NORMAL_USER)))
			.andExpect(status().isForbidden());
		mvc.perform(get(LIST).with(as(applicant, Role.NORMAL_USER))).andExpect(status().isForbidden());
		mvc.perform(get(LIST).with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items").isArray());
	}

	@Test
	void rejectAndRevokeRequireAReasonOfAtMost1000Characters() throws Exception {
		for (String action : new String[] { "reject", "revoke" }) {
			for (String body : new String[] { "{}", "{\"reason\":\"   \"}",
					"{\"reason\":\"" + "a".repeat(1001) + "\"}" }) {
				mvc.perform(post(API + "{id}/" + action, requestId).with(as(admin, Role.ADMIN))
					.contentType(MediaType.APPLICATION_JSON)
					.content(body)).andExpect(status().isUnprocessableEntity());
			}
		}
		assertThat(sql.queryForObject("select status from doctor_verifications where id = ?", String.class, requestId))
			.isEqualTo("PENDING");
		String longest = "b".repeat(1000);
		mvc.perform(post(API + "{id}/reject", requestId).with(as(admin, Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"" + longest + "\"}")).andExpect(status().isOk());
		assertThat(sql.queryForObject("select reason from verification_history_entries where verification_id = ? "
				+ "and action = 'REJECTED'", String.class, requestId)).isEqualTo(longest);
	}

	@Test
	void afterApproveAndRevokeTheOldTokenExpiresAndARefreshCarriesTheNewRole() throws Exception {
		sql.update("update accounts set password_hash = ? where id = ?", passwordEncoder.encode("Flow@12345"),
				applicant);
		MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + applicant + "@example.test\",\"password\":\"Flow@12345\"}"))
			.andExpect(status().isOk()).andReturn();

		mvc.perform(post(API + "{id}/approve", requestId).with(as(admin, Role.ADMIN))).andExpect(status().isOk());
		MvcResult asDoctor = assertExpiredThenRefresh(login, Role.NORMAL_USER, Role.VERIFIED_DOCTOR);

		// The test transaction never commits, so the after-commit cache overwrite is done by hand.
		redis.delete("mediq:token_valid_after:" + applicant);
		mvc.perform(post(API + "{id}/revoke", requestId).with(as(admin, Role.ADMIN))
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Gian lận\"}"))
			.andExpect(status().isOk());
		redis.delete("mediq:token_valid_after:" + applicant);
		assertExpiredThenRefresh(asDoctor, Role.VERIFIED_DOCTOR, Role.NORMAL_USER);
	}

	/** The access token of {@code session} is out of date; its refresh cookie still works. */
	private MvcResult assertExpiredThenRefresh(MvcResult session, Role oldRole, Role newRole) throws Exception {
		String oldToken = accessTokenOf(session);
		assertThat(claimsOf(oldToken)).contains("\"role\":\"" + oldRole.name() + "\"");
		mvc.perform(get("/api/v1/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer " + oldToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));

		MvcResult refreshed = mvc.perform(post("/api/v1/auth/refresh")
				.header(HttpHeaders.ORIGIN, "http://localhost:5173").cookie(session.getResponse().getCookie(RefreshCookieFactory.COOKIE_NAME)))
			.andExpect(status().isOk()).andReturn();
		String newToken = accessTokenOf(refreshed);
		assertThat(claimsOf(newToken)).contains("\"role\":\"" + newRole.name() + "\"");
		mvc.perform(get("/api/v1/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer " + newToken))
			.andExpect(status().isOk());
		return refreshed;
	}

	private static String accessTokenOf(MvcResult result) throws Exception {
		return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
	}

	private static String claimsOf(String token) {
		return new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
	}

	@Test
	void theQueueListsFiltersAndNeverShowsTheFullLicenceNumber() throws Exception {
		UUID doctor = account(Role.VERIFIED_DOCTOR);
		UUID updateId = submitFor(doctor, VerificationType.UPDATE, "TEST-002", "Nhi khoa", "BV Nhi", 2012,
				"2026-12-02T00:00:00Z");
		String mine = "$.items[?(@.requestId=='" + requestId + "')]";
		String update = "$.items[?(@.requestId=='" + updateId + "')]";

		mvc.perform(get(LIST).param("size", "20").with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath(mine).isNotEmpty())
			.andExpect(jsonPath(update).isNotEmpty())
			.andExpect(jsonPath("$.items[?(@.status!='PENDING')]").isEmpty())
			.andExpect(jsonPath(mine + ".licenseNumber").isEmpty())
			.andExpect(jsonPath(mine + ".licenseNumberMasked").isNotEmpty());
		mvc.perform(get(LIST).param("type", "UPDATE").param("size", "20").with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath(update).isNotEmpty())
			.andExpect(jsonPath(mine).isEmpty())
			.andExpect(jsonPath("$.items[?(@.type!='UPDATE')]").isEmpty());
		mvc.perform(get(LIST).param("status", "REJECTED").param("size", "20").with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath(mine).isEmpty());
		mvc.perform(get(LIST).param("status", "DONE").with(as(admin, Role.ADMIN)))
			.andExpect(status().isUnprocessableEntity());
	}

	@Test
	void theDetailServesTheEvidenceOnlyToTheSignedViewer() throws Exception {
		licenseFiles.saveAndFlush(new LicenseFile(requestId, "license/test.png", "cchn.png", "image/png", 3));
		byte[] png = { 1, 2, 3 };
		when(licenseStorage.get("license/test.png")).thenReturn(png);

		MvcResult detail = mvc.perform(get(API + "{id}", requestId).with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(jsonPath("$.licenseNumber").value("TEST-001"))
			.andExpect(jsonPath("$.applicant.id").value(applicant.toString()))
			.andExpect(jsonPath("$.certificateFiles.length()").value(1))
			.andReturn();
		String url = JsonPath.read(detail.getResponse().getContentAsString(), "$.certificateFiles[0].downloadUrl");

		mvc.perform(get(url).with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(header().string("Content-Type", "image/png"))
			.andExpect(content().bytes(png));
		// The address is made for the Admin who asked for it; nobody else can use it, not even the owner.
		mvc.perform(get(url).with(as(applicant, Role.NORMAL_USER))).andExpect(status().isNotFound());
		// A changed signature, a guest and a purged file are refused too.
		char last = url.charAt(url.length() - 1);
		mvc.perform(get(url.substring(0, url.length() - 1) + (last == 'A' ? 'B' : 'A')).with(as(admin, Role.ADMIN)))
			.andExpect(status().isNotFound());
		mvc.perform(get(url)).andExpect(status().isUnauthorized());
		sql.update("update license_files set purged_at = now(), original_filename = null where verification_id = ?",
				requestId);
		entityManager.clear();
		mvc.perform(get(url).with(as(admin, Role.ADMIN))).andExpect(status().isNotFound());
	}

	@Test
	void anUnknownOrMalformedRequestIdIsRefusedOnEveryEndpoint() throws Exception {
		UUID unknown = UUID.randomUUID();
		mvc.perform(get(API + "{id}", unknown).with(as(admin, Role.ADMIN))).andExpect(status().isNotFound());
		mvc.perform(post(API + "{id}/approve", unknown).with(as(admin, Role.ADMIN))).andExpect(status().isNotFound());
		mvc.perform(post(API + "{id}/reopen", unknown).with(as(admin, Role.ADMIN))).andExpect(status().isNotFound());
		mvc.perform(post(API + "{id}/reject", unknown).with(as(admin, Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"x\"}")).andExpect(status().isNotFound());
		mvc.perform(get(API + "not-a-uuid").with(as(admin, Role.ADMIN))).andExpect(status().isUnprocessableEntity());
	}

	@Test
	void approvingAnUpdateRefreshesTheProfileInsteadOfAddingOne() throws Exception {
		mvc.perform(post(API + "{id}/approve", requestId).with(as(admin, Role.ADMIN))).andExpect(status().isOk());
		UUID update = submitFor(applicant, VerificationType.UPDATE, "TEST-001", "Nhi khoa", "BV Nhi Đồng", 2012,
				"2026-12-10T00:00:00Z");

		mvc.perform(post(API + "{id}/approve", update).with(as(admin, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("APPROVED"))
			.andExpect(jsonPath("$.applicantRole").value("VERIFIED_DOCTOR"));

		entityManager.flush();
		assertThat(sql.queryForObject("select count(*) from doctor_profiles where account_id = ?", Integer.class,
				applicant)).isEqualTo(1);
		assertThat(sql.queryForMap("select specialty, workplace from doctor_profiles where account_id = ?", applicant))
			.containsEntry("specialty", "Nhi khoa")
			.containsEntry("workplace", "BV Nhi Đồng");
		assertThat(sql.queryForObject("select practice_start_year from doctor_profiles where account_id = ?",
				Integer.class, applicant)).isEqualTo(2012);
		assertThat(sql.queryForObject("select role from accounts where id = ?", String.class, applicant))
			.isEqualTo("VERIFIED_DOCTOR");
	}

	@Test
	void everyDecisionHasItsOwnNotificationAndTheCancelledUpdateHasNone() throws Exception {
		mvc.perform(post(API + "{id}/reject", requestId).with(as(admin, Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"Ảnh không rõ\"}")).andExpect(status().isOk());
		mvc.perform(post(API + "{id}/reopen", requestId).with(as(admin, Role.ADMIN))).andExpect(status().isOk());
		mvc.perform(post(API + "{id}/approve", requestId).with(as(admin, Role.ADMIN))).andExpect(status().isOk());
		UUID pendingUpdate = submit(VerificationType.UPDATE, "2026-12-10T00:00:00Z");
		mvc.perform(post(API + "{id}/revoke", requestId).with(as(admin, Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"Giả mạo\"}")).andExpect(status().isOk());
		entityManager.flush();

		assertThat(sql.queryForList("select type from notifications where recipient_id = ? and related_id = ? "
				+ "order by type", String.class, applicant, requestId))
			.containsExactly("VERIFICATION_APPROVED", "VERIFICATION_REJECTED", "VERIFICATION_REVOKED");
		// The event of a notification is the history row of its decision, and no row is reused.
		assertThat(sql.queryForObject("select count(distinct n.event_id) from notifications n "
				+ "join verification_history_entries h on h.id = n.event_id and h.verification_id = n.related_id "
				+ "where n.related_id = ?", Integer.class, requestId)).isEqualTo(3);
		// CANCELLED is not a decision on the applicant: it sends nothing.
		assertThat(sql.queryForObject("select count(*) from notifications where related_id = ?", Integer.class,
				pendingUpdate)).isZero();
		assertThat(sql.queryForObject("select count(*) from verification_history_entries "
				+ "where verification_id = ? and action = 'CANCELLED'", Integer.class, pendingUpdate)).isEqualTo(1);
		assertThat(sql.queryForList("select reason from verification_history_entries where verification_id = ? "
				+ "and action in ('REJECTED', 'REVOKED') order by occurred_at, id", String.class, requestId))
			.containsExactlyInAnyOrder("Ảnh không rõ", "Giả mạo");
	}

	@Test
	void aSuspendedApplicantCannotBeApprovedButCanBeRejected() throws Exception {
		sql.update("update accounts set status = 'SUSPENDED' where id = ?", applicant);

		mvc.perform(post(API + "{id}/approve", requestId).with(as(admin, Role.ADMIN)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("APPLICANT_SUSPENDED"));
		assertThat(actions()).containsExactly("SUBMITTED");
		assertThat(sql.queryForObject("select role from accounts where id = ?", String.class, applicant))
			.isEqualTo("NORMAL_USER");
		assertThat(sql.queryForObject("select count(*) from doctor_profiles where account_id = ?", Integer.class,
				applicant)).isZero();

		mvc.perform(post(API + "{id}/reject", requestId).with(as(admin, Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"Hồ sơ không hợp lệ\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REJECTED"));
	}

	@Test
	void theHistoryOfADecisionCannotBeChanged() {
		assertThatThrownBy(() -> sql.update("update verification_history_entries set reason = 'sửa' "
				+ "where verification_id = ?", requestId)).hasMessageContaining("append-only");
	}

	@Test
	void theHistoryOfADecisionCannotBeDeleted() {
		assertThatThrownBy(() -> sql.update("delete from verification_history_entries where verification_id = ?",
				requestId)).hasMessageContaining("append-only");
	}

	/** Looks the notification up by type: the ones of one test share a timestamp, so their order is not fixed. */
	private void assertThatApplicantSees(Role role, String type) throws Exception {
		String ofType = "$.items[?(@.type=='" + type + "')]";
		mvc.perform(get("/api/v1/notifications").with(as(applicant, role)))
			.andExpect(status().isOk())
			.andExpect(jsonPath(ofType + ".target.targetType").value("VERIFICATION"))
			.andExpect(jsonPath(ofType + ".target.targetId").value(requestId.toString()));
	}

	private List<String> actions() {
		entityManager.flush();
		return sql.queryForList("select action from verification_history_entries where verification_id = ? "
				+ "order by occurred_at, id", String.class, requestId);
	}

	private UUID submit(VerificationType type, String consentedAt) {
		return submitFor(applicant, type, "TEST-001", "Tim mạch", "Phòng khám", 2015, consentedAt);
	}

	private UUID submitFor(UUID account, VerificationType type, String licenseNumber, String specialty,
			String workplace, int startYear, String consentedAt) {
		UUID id = verifications.saveAndFlush(new DoctorVerification(account, type, licenseNumber, specialty, "Bác sĩ",
				workplace, (short) startYear, Instant.parse(consentedAt), "v1")).getId();
		history.saveAndFlush(new VerificationHistoryEntry(id, account, HistoryAction.SUBMITTED, null,
				VerificationStatus.PENDING, null));
		return id;
	}

	private UUID account(Role role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Verification flow user', 'unused-test-hash', true, ?)
				""", id, id + "@example.test", "flow." + id, role.name());
		return id;
	}

	private RequestPostProcessor as(UUID account, Role role) {
		String token = tokens.issueAccessToken(account, role, "ACTIVE").token();
		return request -> {
			request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
			return request;
		};
	}

}
