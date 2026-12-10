package com.mediq.moderation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.ImageInfo;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.moderation.dto.AuthorSummary;
import com.mediq.moderation.dto.ContentRemovalResponse;
import com.mediq.moderation.dto.DashboardResponse;
import com.mediq.moderation.dto.DashboardResponse.AccountRoleCounts;
import com.mediq.moderation.dto.DashboardResponse.AccountStatusGroups;
import com.mediq.moderation.dto.DashboardResponse.DashboardShortcuts;
import com.mediq.moderation.dto.DashboardResponse.ReportStatusCounts;
import com.mediq.moderation.dto.ReportCreated;
import com.mediq.moderation.dto.ReportSummary;
import com.mediq.moderation.dto.ReportTransitionResponse;
import com.mediq.moderation.dto.ReportedImagesResponse;
import com.mediq.moderation.entity.Report.Status;
import com.mediq.moderation.entity.Report.TargetType;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = { ReportController.class, AdminReportController.class, AdminContentRemovalController.class,
		AdminDashboardController.class })
@Import(SecurityConfig.class)
class ReportAndModerationControllersWebTest {

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ReportService reportService;

	@MockitoBean
	private AdminReportService adminReportService;

	@MockitoBean
	private ContentRemovalService contentRemovalService;

	@MockitoBean
	private AdminDashboardService adminDashboardService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	private UUID adminId;
	private UUID memberId;

	@BeforeEach
	void setUp() {
		adminId = UUID.randomUUID();
		memberId = UUID.randomUUID();
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	@Test
	void enforcesRolesOnReportsAndAdminModerationEndpoints() throws Exception {
		mvc.perform(post("/api/v1/reports").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		mvc.perform(post("/api/v1/reports")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(get("/api/v1/admin/reports").with(bearerFor(Role.NORMAL_USER)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(post("/api/v1/admin/content-removals")
			.with(bearerFor(Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(get("/api/v1/admin/dashboard").with(bearerFor(Role.NORMAL_USER)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(reportService, adminReportService, contentRemovalService, adminDashboardService);
	}

	@Test
	void validatesSubmitReportPayloadAndCreatesReport() throws Exception {
		UUID targetId = UUID.randomUUID();
		UUID reportId = UUID.randomUUID();
		Instant now = Instant.parse("2026-12-06T12:00:00Z");

		mvc.perform(post("/api/v1/reports")
			.with(bearerFor(Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"QUESTION\",\"reason\":\"   \"}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

		mvc.perform(post("/api/v1/reports")
			.with(bearerFor(Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"INVALID\",\"targetId\":\"" + targetId + "\",\"reason\":\"Spam\"}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("targetType"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));

		when(reportService.submitReport(memberId, TargetType.QUESTION, targetId, "Dangerous advice"))
			.thenReturn(new ReportCreated(reportId, TargetType.QUESTION, targetId, "Dangerous advice", Status.PENDING,
					now));

		mvc.perform(post("/api/v1/reports")
			.with(bearerFor(Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"targetType\":\"QUESTION\",\"targetId\":\"" + targetId
					+ "\",\"reason\":\"  Dangerous advice  \"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(reportId.toString()))
			.andExpect(jsonPath("$.status").value("PENDING"));
	}

	@Test
	void listsReportsTransitionsAndImagesForAdmin() throws Exception {
		UUID reportId = UUID.randomUUID();
		UUID targetId = UUID.randomUUID();
		Instant now = Instant.parse("2026-12-06T12:00:00Z");

		mvc.perform(get("/api/v1/admin/reports?status=BAD").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("status"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));

		ReportSummary summary = new ReportSummary(reportId, TargetType.QUESTION, targetId, "Excerpt", "Reason",
				new AuthorSummary(memberId, "lan", "Lan", null, false), now, Status.PENDING);
		when(adminReportService.listReports(new PageQuery(1, 20), Status.PENDING, TargetType.QUESTION, null))
			.thenReturn(new PaginationResponse<>(List.of(summary), 1, 20, 1, 1));

		mvc.perform(get("/api/v1/admin/reports?status=PENDING&targetType=QUESTION").with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].id").value(reportId.toString()))
			.andExpect(jsonPath("$.items[0].status").value("PENDING"));

		UUID imageId = UUID.randomUUID();
		when(adminReportService.getReportedImages(reportId)).thenReturn(new ReportedImagesResponse(List.of(
				new ImageInfo(imageId, "https://cdn/orig.jpg", "https://cdn/disp.webp", "https://cdn/thumb.webp"))));

		mvc.perform(get("/api/v1/admin/reports/{id}/images", reportId).with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.images[0].imageId").value(imageId.toString()));

		when(adminReportService.startReview(eq(adminId), eq(reportId), any()))
			.thenReturn(new ReportTransitionResponse(reportId, Status.REVIEWING, now));
		mvc.perform(post("/api/v1/admin/reports/{id}/review", reportId).with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REVIEWING"));

		verify(adminReportService).startReview(eq(adminId), eq(reportId), any());
	}

	@Test
	void validatesContentRemovalAndReturnsDashboardKpis() throws Exception {
		UUID contentId = UUID.randomUUID();
		Instant now = Instant.parse("2026-12-06T12:00:00Z");

		mvc.perform(post("/api/v1/admin/content-removals")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"contentType\":\"ACCOUNT\",\"contentId\":\"" + contentId + "\"}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("contentType"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));

		when(contentRemovalService.removeContent(eq(adminId), eq(ContentType.QUESTION), eq(contentId), isNull(), any()))
			.thenReturn(new ContentRemovalResponse(ContentType.QUESTION, contentId, "DELETED", now));

		mvc.perform(post("/api/v1/admin/content-removals")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"contentType\":\"QUESTION\",\"contentId\":\"" + contentId + "\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DELETED"));

		DashboardResponse dashboard = new DashboardResponse(now,
				new AccountStatusGroups(AccountRoleCounts.of(10, 2), AccountRoleCounts.of(1, 0)), 25, 5, 3,
				new ReportStatusCounts(4, 1), DashboardShortcuts.DEFAULT);
		when(adminDashboardService.getDashboard()).thenReturn(dashboard);

		mvc.perform(get("/api/v1/admin/dashboard").with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accounts.active.total").value(12))
			.andExpect(jsonPath("$.activeQuestions").value(25))
			.andExpect(jsonPath("$.reports.pending").value(4))
			.andExpect(jsonPath("$.shortcuts.tags").value("/admin/tags"));
	}

	private JwtRequestPostProcessor bearerFor(Role role) {
		Instant now = Instant.now();
		UUID subject = role == Role.ADMIN ? adminId : memberId;
		return jwt()
			.jwt(builder -> builder.subject(subject.toString())
				.jti(UUID.randomUUID().toString())
				.issuedAt(now)
				.expiresAt(now.plusSeconds(300))
				.claim(JwtTokenProvider.CLAIM_TOKEN_TYPE, JwtTokenProvider.TOKEN_TYPE_ACCESS)
				.claim(JwtTokenProvider.CLAIM_STATUS, "ACTIVE")
				.claim(JwtTokenProvider.CLAIM_ROLE, role.name()))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role.name()));
	}

}
