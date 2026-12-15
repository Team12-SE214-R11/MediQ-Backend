package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;

import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.verification.LicenseStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "mediq.scheduling.enabled=false")
@AutoConfigureMockMvc
@Testcontainers
class DoctorDecisionInboxIntegrationTest {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired private MockMvc mvc;
	@Autowired private JdbcTemplate sql;
	@Autowired private JwtTokenProvider tokens;
	@Autowired private JsonMapper json;
	@Autowired private LicenseStorage licenses;

	private UUID applicant;
	private UUID admin;
	private UUID requestId;

	@BeforeEach
	void submitApplication() throws Exception {
		applicant = newAccount(Role.NORMAL_USER);
		admin = sql.queryForList("select id from accounts where role = 'ADMIN'", UUID.class)
			.stream().findFirst().orElseGet(() -> newAccount(Role.ADMIN));
		requestId = submit("/api/v1/verification-requests", Role.NORMAL_USER);
		assertThat(inbox(Role.NORMAL_USER).size()).isZero();
	}

	private UUID submit(String path, Role role) throws Exception {
		var png = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", png);
		var response = mvc.perform(multipart(path)
			.file(new MockMultipartFile("certificateFiles", "fixture.png", "image/png", png.toByteArray()))
			.header(HttpHeaders.AUTHORIZATION, bearer(applicant, role))
			.param("licenseNumber", "TEST-" + applicant).param("specialty", "General medicine")
			.param("professionalTitle", "Doctor").param("workplace", "Synthetic clinic")
			.param("practiceStartYear", "2018").param("consentAccepted", "true"))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING"))
			.andReturn().getResponse();
		return UUID.fromString(json.readTree(response.getContentAsByteArray()).required("requestId").asString());
	}

	@AfterEach
	void removeTestLicenseFiles() {
		licenses.deleteQuietly(sql.queryForList("""
				select f.object_key from license_files f join doctor_verifications v on v.id = f.verification_id
				where v.account_id = ?
				""", String.class, applicant));
	}

	@Test
	void approvalAndRevocationUpdateRoleAndNotifyTheApplicantOncePerDecision() throws Exception {
		decision(bearer(applicant, Role.NORMAL_USER), "approve", null).andExpect(status().isForbidden());
		decision(bearer(admin, Role.ADMIN), "approve", null)
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"))
			.andExpect(jsonPath("$.applicantRole").value("VERIFIED_DOCTOR"));
		decision(bearer(admin, Role.ADMIN), "approve", null).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_STATE"));
		assertThat(role()).isEqualTo("VERIFIED_DOCTOR");
		var approved = inbox(Role.VERIFIED_DOCTOR);
		assertThat(approved.size()).isOne();
		assertNotice(approved.get(0), "VERIFICATION_APPROVED");
		assertDecisionRecorded("APPROVED");

		mvc.perform(put("/api/v1/doctors/me/visibility").header(HttpHeaders.AUTHORIZATION, bearer(applicant, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("hidden", true))))
			.andExpect(status().isOk()).andExpect(jsonPath("$.hidden").value(true));
		UUID pendingUpdate = submit("/api/v1/verification-requests/updates", Role.VERIFIED_DOCTOR);
		String reason = "Giấy phép thử nghiệm đã hết hạn.";
		decision(bearer(admin, Role.ADMIN), "revoke", reason)
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVOKED"))
			.andExpect(jsonPath("$.applicantRole").value("NORMAL_USER"))
			.andExpect(jsonPath("$.cancelledRequestId").value(pendingUpdate.toString()));
		assertThat(sql.queryForList("select action from verification_history_entries where verification_id = ? "
			+ "order by occurred_at, id", String.class, pendingUpdate)).containsExactly("SUBMITTED", "CANCELLED");
		mvc.perform(get("/api/v1/doctors/{id}", applicant).header(HttpHeaders.AUTHORIZATION, bearer(applicant, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.verificationStatus").value("REVOKED"))
			.andExpect(jsonPath("$.user.verifiedDoctor").value(false)).andExpect(jsonPath("$.hidden").value(true));
		assertThat(role()).isEqualTo("NORMAL_USER");
		var revoked = inbox(Role.NORMAL_USER);
		assertThat(revoked.size()).isEqualTo(2);
		assertNotice(revoked.get(0), "VERIFICATION_REVOKED");
		assertThat(revoked.get(0).required("summary").asString()).contains(reason);
		assertDecisionRecorded("REVOKED");
	}

	@Test
	void rejectionReturnsTheReasonInTheApplicantsInboxOnlyAfterAValidDecision() throws Exception {
		String adminToken = bearer(admin, Role.ADMIN);
		decision(adminToken, "reject", "  ").andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		assertThat(inbox(Role.NORMAL_USER).size()).isZero();
		String reason = "Ảnh chứng chỉ thử nghiệm không rõ.";
		decision(adminToken, "reject", reason).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REJECTED"));
		decision(adminToken, "reject", reason).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_STATE"));
		var rejected = inbox(Role.NORMAL_USER);
		assertThat(rejected.size()).isOne();
		assertNotice(rejected.get(0), "VERIFICATION_REJECTED");
		assertThat(rejected.get(0).required("summary").asString()).contains(reason);
		assertThat(role()).isEqualTo("NORMAL_USER");
		assertDecisionRecorded("REJECTED");
		UUID other = newAccount(Role.NORMAL_USER);
		mvc.perform(get("/api/v1/notifications").header(HttpHeaders.AUTHORIZATION, bearer(other, Role.NORMAL_USER)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(0)));
	}

	@Test
	void failedNotificationInsertRollsBackTheEntireApprovalAndAllowsRetry() throws Exception {
		// This PostgreSQL instance belongs to the test class. Only this applicant's approval is rejected.
		sql.execute("""
				alter table notifications add constraint test_reject_approval_notice
				check (type <> 'VERIFICATION_APPROVED' or recipient_id <> '%s'::uuid) not valid
				""".formatted(applicant));
		try {
			decision(bearer(admin, Role.ADMIN), "approve", null).andExpect(status().isInternalServerError())
				.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
		}
		finally {
			sql.execute("alter table notifications drop constraint test_reject_approval_notice");
		}

		assertThat(role()).isEqualTo("NORMAL_USER");
		assertThat(sql.queryForObject("select status from doctor_verifications where id = ?", String.class, requestId))
			.isEqualTo("PENDING");
		assertThat(sql.queryForList("select id from doctor_profiles where account_id = ?", UUID.class, applicant)).isEmpty();
		assertThat(sql.queryForList("select action from verification_history_entries where verification_id = ?",
				String.class, requestId)).containsExactly("SUBMITTED");
		assertThat(sql.queryForList("select id from audit_logs where target_id = ?", UUID.class, requestId)).isEmpty();
		assertThat(inbox(Role.NORMAL_USER).size()).isZero();

		decision(bearer(admin, Role.ADMIN), "approve", null).andExpect(status().isOk());
		assertDecisionRecorded("APPROVED");
		assertThat(inbox(Role.VERIFIED_DOCTOR).size()).isOne();
	}

	private ResultActions decision(String bearer, String action, String reason) throws Exception {
		var request = post("/api/v1/admin/verification-requests/{id}/{action}", requestId, action)
			.header(HttpHeaders.AUTHORIZATION, bearer);
		if (reason != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("reason", reason)));
		}
		return mvc.perform(request);
	}

	private JsonNode inbox(Role currentRole) throws Exception {
		var response = mvc.perform(get("/api/v1/notifications").param("status", "UNREAD")
			.header(HttpHeaders.AUTHORIZATION, bearer(applicant, currentRole)))
			.andExpect(status().isOk()).andReturn().getResponse();
		return json.readTree(response.getContentAsByteArray()).required("items");
	}

	private void assertNotice(JsonNode item, String type) {
		assertThat(item.required("type").asString()).isEqualTo(type);
		assertThat(item.required("status").asString()).isEqualTo("UNREAD");
		JsonNode target = item.required("target");
		assertThat(target.required("targetType").asString()).isEqualTo("VERIFICATION");
		assertThat(target.required("targetId").asString()).isEqualTo(requestId.toString());
		assertThat(target.required("contentAvailable").asBoolean()).isTrue();
	}

	private void assertDecisionRecorded(String action) {
		String type = "VERIFICATION_" + action;
		assertThat(sql.queryForObject("""
				select count(*) from notifications n join verification_history_entries h on h.id = n.event_id
				where h.verification_id = ? and h.action = ? and n.type = ? and n.recipient_id = ?
				""", Integer.class, requestId, action, type, applicant)).isOne();
		assertThat(sql.queryForObject("""
				select count(*) from audit_logs where target_id = ? and action = ? and actor_id = ?
				""", Integer.class, requestId, type, admin)).isOne();
	}

	private String role() {
		return sql.queryForObject("select role from accounts where id = ?", String.class, applicant);
	}

	private String bearer(UUID id, Role role) {
		return "Bearer " + tokens.issueAccessToken(id, role, "ACTIVE").token();
	}

	private UUID newAccount(Role role) {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash, email_verified, role)
				values (?, ?, ?, 'Synthetic verifier', 'unused-hash', true, ?)
				""", id, id + "@example.test", "verify." + id, role.name());
		return id;
	}
}
