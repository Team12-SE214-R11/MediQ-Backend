package com.mediq.verification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.AccountStatus;
import com.mediq.verification.dto.AdminApplicant;
import com.mediq.verification.dto.AdminVerificationDetail;
import com.mediq.verification.dto.AdminVerificationItem;
import com.mediq.verification.dto.LicenseFileView;
import com.mediq.verification.dto.ReopenResult;
import com.mediq.verification.dto.ReviewDecision;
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

/** API-DV-06..12: who may call, how input is checked, and what the Admin gets back. */
@WebMvcTest(controllers = AdminVerificationController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class AdminVerificationControllerWebTest {

	private static final UUID ADMIN = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID REQUEST = UUID.fromString("0a1b2c3d-1111-4222-8333-444455556666");
	private static final UUID APPLICANT = UUID.fromString("9f9f9f9f-2222-4333-8444-555566667777");
	private static final String BASE = "/api/v1/admin/verification-requests";
	private static final Instant AT = Instant.parse("2026-12-16T03:00:00Z");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AdminVerificationService service;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@BeforeEach
	void stubActiveAccountLookup() {
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	private static JwtRequestPostProcessor as(Role role) {
		return jwt().jwt(j -> j.subject(ADMIN.toString())
			.jti(UUID.randomUUID().toString())
			.issuedAt(Instant.now())
			.claim(JwtTokenProvider.CLAIM_ROLE, role.name())
			.claim(JwtTokenProvider.CLAIM_STATUS, "ACTIVE")
			.claim(JwtTokenProvider.CLAIM_TOKEN_TYPE, JwtTokenProvider.TOKEN_TYPE_ACCESS))
			.authorities(new SimpleGrantedAuthority(role.authority()));
	}

	private static AuthorSummary author() {
		return new AuthorSummary(APPLICANT, "applicant", "Applicant", null, false);
	}

	private static ReviewDecision decision(VerificationStatus status, Role role, String reason) {
		return new ReviewDecision(REQUEST, status, role, ADMIN, AT, reason, null, "ok");
	}

	@Test
	void aGuestIsRefusedEverywhere() throws Exception {
		mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
		mvc.perform(get(BASE + "/" + REQUEST)).andExpect(status().isUnauthorized());
		mvc.perform(post(BASE + "/" + REQUEST + "/approve")).andExpect(status().isUnauthorized());
		verifyNoInteractions(service);
	}

	@Test
	void everyOtherRoleGets403OnEveryEndpoint() throws Exception {
		for (Role role : new Role[] { Role.NORMAL_USER, Role.VERIFIED_DOCTOR }) {
			mvc.perform(get(BASE).with(as(role)))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
			mvc.perform(get(BASE + "/" + REQUEST).with(as(role))).andExpect(status().isForbidden());
			for (String action : new String[] { "approve", "reject", "revoke", "reopen" }) {
				mvc.perform(post(BASE + "/" + REQUEST + "/" + action).with(as(role))
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"reason\":\"x\"}")).andExpect(status().isForbidden());
			}
		}
		verifyNoInteractions(service);
	}

	@Test
	void theQueueDefaultsToPendingAndNeverShowsTheFullLicenceNumber() throws Exception {
		AdminVerificationItem item = new AdminVerificationItem(REQUEST, VerificationType.NEW, VerificationStatus.PENDING,
				"01****", "Tim mạch", AT, null, null, null, null, author());
		when(service.list(eq(VerificationStatus.PENDING), isNull(), any(PageQuery.class)))
			.thenReturn(new PaginationResponse<>(List.of(item), 1, 20, 1, 1));

		mvc.perform(get(BASE).with(as(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].requestId").value(REQUEST.toString()))
			.andExpect(jsonPath("$.items[0].status").value("PENDING"))
			.andExpect(jsonPath("$.items[0].licenseNumberMasked").value("01****"))
			.andExpect(jsonPath("$.items[0].licenseNumber").doesNotExist())
			.andExpect(jsonPath("$.totalItems").value(1));
	}

	@Test
	void theQueueCanBeFilteredByStatusAndType() throws Exception {
		when(service.list(eq(VerificationStatus.REJECTED), eq(VerificationType.UPDATE), any(PageQuery.class)))
			.thenReturn(new PaginationResponse<>(List.of(), 1, 20, 0, 0));

		mvc.perform(get(BASE).param("status", "REJECTED").param("type", "UPDATE").with(as(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items").isEmpty());
		verify(service).list(eq(VerificationStatus.REJECTED), eq(VerificationType.UPDATE), any(PageQuery.class));
	}

	@Test
	void anUnknownStatusOrTypeIsA422() throws Exception {
		mvc.perform(get(BASE).param("status", "DONE").with(as(Role.ADMIN)))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		mvc.perform(get(BASE).param("type", "OTHER").with(as(Role.ADMIN))).andExpect(status().isUnprocessableEntity());
		verifyNoInteractions(service);
	}

	@Test
	void theDetailCarriesTheFilesAndIsNeverCached() throws Exception {
		LicenseFileView file = new LicenseFileView(UUID.randomUUID(), "cchn.png", "image/png", 3, AT, null,
				"/api/v1/verification-requests/files/x?expires=1&signature=s", AT.plusSeconds(900));
		AdminVerificationDetail detail = new AdminVerificationDetail(REQUEST, VerificationType.NEW,
				VerificationStatus.PENDING, "01****", "Tim mạch", AT, null, null, null, null,
				new AdminApplicant(APPLICANT, "applicant", "Applicant", null, false, "a@example.test",
						Role.NORMAL_USER, AccountStatus.ACTIVE),
				"012345", "Bác sĩ", "Bệnh viện", (short) 2016, AT, "v1.0", null, List.of(file));
		when(service.get(ADMIN, REQUEST)).thenReturn(detail);

		mvc.perform(get(BASE + "/" + REQUEST).with(as(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(jsonPath("$.licenseNumber").value("012345"))
			.andExpect(jsonPath("$.applicant.id").value(APPLICANT.toString()))
			.andExpect(jsonPath("$.certificateFiles[0].downloadUrl").value(file.downloadUrl()));
	}

	@Test
	void anUnknownRequestIsA404AndAMalformedIdIsA422() throws Exception {
		when(service.get(ADMIN, REQUEST)).thenThrow(AppException.notFound());

		mvc.perform(get(BASE + "/" + REQUEST).with(as(Role.ADMIN))).andExpect(status().isNotFound());
		mvc.perform(get(BASE + "/not-a-uuid").with(as(Role.ADMIN))).andExpect(status().isUnprocessableEntity());
		mvc.perform(post(BASE + "/not-a-uuid/approve").with(as(Role.ADMIN)))
			.andExpect(status().isUnprocessableEntity());
	}

	@Test
	void approveRevokeAndReopenReturnTheOutcome() throws Exception {
		when(service.approve(eq(ADMIN), eq(REQUEST), any()))
			.thenReturn(decision(VerificationStatus.APPROVED, Role.VERIFIED_DOCTOR, null));
		when(service.revoke(eq(ADMIN), eq(REQUEST), eq("giả mạo"), any()))
			.thenReturn(decision(VerificationStatus.REVOKED, Role.NORMAL_USER, "giả mạo"));
		when(service.reopen(eq(ADMIN), eq(REQUEST), any()))
			.thenReturn(new ReopenResult(REQUEST, VerificationStatus.PENDING, AT, ADMIN, "ok"));

		mvc.perform(post(BASE + "/" + REQUEST + "/approve").with(as(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("APPROVED"))
			.andExpect(jsonPath("$.applicantRole").value("VERIFIED_DOCTOR"));
		mvc.perform(post(BASE + "/" + REQUEST + "/revoke").with(as(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"giả mạo\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REVOKED"))
			.andExpect(jsonPath("$.applicantRole").value("NORMAL_USER"))
			.andExpect(jsonPath("$.reason").value("giả mạo"));
		mvc.perform(post(BASE + "/" + REQUEST + "/reopen").with(as(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PENDING"));
	}

	@Test
	void rejectAndRevokeNeedAReasonOfAtMost1000CharactersBeforeTheService() throws Exception {
		for (String action : new String[] { "reject", "revoke" }) {
			for (String body : new String[] { "{}", "{\"reason\":\"\"}", "{\"reason\":\"   \"}",
					"{\"reason\":\"" + "a".repeat(1001) + "\"}" }) {
				mvc.perform(post(BASE + "/" + REQUEST + "/" + action).with(as(Role.ADMIN))
					.contentType(MediaType.APPLICATION_JSON)
					.content(body))
					.andExpect(status().isUnprocessableEntity())
					.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
			}
			// No body at all is a structural problem, not a field error.
			mvc.perform(post(BASE + "/" + REQUEST + "/" + action).with(as(Role.ADMIN))).andExpect(status().isBadRequest());
		}
		verifyNoInteractions(service);
	}

	@Test
	void aReasonOfExactly1000CharactersIsPassedOn() throws Exception {
		String reason = "a".repeat(1000);
		when(service.reject(eq(ADMIN), eq(REQUEST), eq(reason), any()))
			.thenReturn(decision(VerificationStatus.REJECTED, Role.NORMAL_USER, reason));

		mvc.perform(post(BASE + "/" + REQUEST + "/reject").with(as(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"" + reason + "\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REJECTED"));
	}

	@Test
	void aStateConflictOfTheServiceIsA409() throws Exception {
		when(service.approve(eq(ADMIN), eq(REQUEST), any()))
			.thenThrow(new AppException(VerificationErrorCode.INVALID_VERIFICATION_STATE));

		mvc.perform(post(BASE + "/" + REQUEST + "/approve").with(as(Role.ADMIN)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_STATE"));
	}

}
