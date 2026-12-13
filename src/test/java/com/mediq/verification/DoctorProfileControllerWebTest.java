package com.mediq.verification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.content.ArticleService;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.verification.dto.DoctorProfileView;
import com.mediq.verification.dto.VisibilityResponse;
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

@WebMvcTest(controllers = DoctorProfileController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class DoctorProfileControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private DoctorProfileService doctorProfileService;

	@MockitoBean
	private ArticleService articleService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@BeforeEach
	void stubActiveAccountLookup() {
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	private static JwtRequestPostProcessor as(UUID id, Role role) {
		return jwt().jwt(j -> j.subject(id.toString())
			.jti(UUID.randomUUID().toString())
			.issuedAt(Instant.now())
			.claim(JwtTokenProvider.CLAIM_ROLE, role.name())
			.claim(JwtTokenProvider.CLAIM_STATUS, "ACTIVE")
			.claim(JwtTokenProvider.CLAIM_TOKEN_TYPE, JwtTokenProvider.TOKEN_TYPE_ACCESS))
			.authorities(new SimpleGrantedAuthority(role.authority()));
	}

	@Test
	void aVerifiedDoctorHidesTheProfile() throws Exception {
		when(doctorProfileService.setHidden(ME, true, null))
			.thenReturn(new VisibilityResponse(true, "v1.0", Instant.parse("2026-11-20T10:00:00Z")));

		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"hidden\":true}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.hidden").value(true))
			.andExpect(jsonPath("$.consentVersion").value("v1.0"))
			.andExpect(jsonPath("$.consentedAt").value("2026-11-20T10:00:00Z"));
		verify(doctorProfileService).setHidden(ME, true, null);
	}

	@Test
	void aRevokedDoctorWhoIsNowANormalUserReachesTheService() throws Exception {
		when(doctorProfileService.setHidden(ME, false, true))
			.thenReturn(new VisibilityResponse(false, "v1.0", Instant.parse("2026-11-20T10:00:00Z")));

		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"hidden\":false,\"consentAccepted\":true}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.hidden").value(false));
		verify(doctorProfileService).setHidden(ME, false, true);
	}

	@Test
	void aMissingFlagIsRejectedBeforeTheService() throws Exception {
		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verifyNoInteractions(doctorProfileService);
	}

	@Test
	void showingAgainWithoutConsentIsA409WithTheVersionToAccept() throws Exception {
		when(doctorProfileService.setHidden(ME, false, null)).thenThrow(
				AppException.withDetails(VerificationErrorCode.CONSENT_REQUIRED, Map.of("consentVersion", "v1.1")));

		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"hidden\":false}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"))
			.andExpect(jsonPath("$.details.consentVersion").value("v1.1"));
	}

	private static final UUID DOCTOR = UUID.fromString("0f0c2e6a-1d6d-4a0e-9a53-0d6b3c1d9e11");

	private static DoctorProfileView view(Boolean pendingUpdate) {
		return new DoctorProfileView(UUID.fromString("80f35ec1-359c-42c8-a868-ceb8eaf973e5"),
				new AuthorSummary(DOCTOR, "bs_lan", "BS Lan", null, true), "Bác sĩ", "Tim mạch", "BV Chợ Rẫy", 2010,
				16, "*2345", "Tiểu sử", 3, "APPROVED", false, null, pendingUpdate);
	}

	@Test
	void everyKindOfMemberReadsAProfileAndAnUnaskedFlagIsLeftOut() throws Exception {
		when(doctorProfileService.getProfile(any(), any(), eq(DOCTOR))).thenReturn(view(null));

		for (Role role : new Role[] { Role.NORMAL_USER, Role.VERIFIED_DOCTOR, Role.ADMIN }) {
			mvc.perform(get("/api/v1/doctors/" + DOCTOR).with(as(ME, role)))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.profileId").value("80f35ec1-359c-42c8-a868-ceb8eaf973e5"))
				.andExpect(jsonPath("$.user.username").value("bs_lan"))
				.andExpect(jsonPath("$.licenseNumberMasked").value("*2345"))
				.andExpect(jsonPath("$.experienceYears").value(16))
				.andExpect(jsonPath("$.activeArticleCount").value(3))
				.andExpect(jsonPath("$.verificationStatus").value("APPROVED"))
				.andExpect(jsonPath("$.revokedLabel").doesNotExist())
				.andExpect(jsonPath("$.pendingUpdate").doesNotExist());
			verify(doctorProfileService).getProfile(ME, role, DOCTOR);
			org.mockito.Mockito.clearInvocations(doctorProfileService);
		}
	}

	@Test
	void theOwnerGetsThePendingUpdateFlag() throws Exception {
		when(doctorProfileService.getProfile(ME, Role.VERIFIED_DOCTOR, ME)).thenReturn(view(true));

		mvc.perform(get("/api/v1/doctors/" + ME).with(as(ME, Role.VERIFIED_DOCTOR)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.pendingUpdate").value(true));
	}

	@Test
	void aMissingOrHiddenProfileIsA404() throws Exception {
		when(doctorProfileService.getProfile(any(), any(), eq(DOCTOR))).thenThrow(AppException.notFound());

		mvc.perform(get("/api/v1/doctors/" + DOCTOR).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void aMalformedIdIsRejectedBeforeTheService() throws Exception {
		mvc.perform(get("/api/v1/doctors/not-a-uuid").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verifyNoInteractions(doctorProfileService);
	}

	@Test
	void aGuestIsRefusedAProfile() throws Exception {
		mvc.perform(get("/api/v1/doctors/" + DOCTOR)).andExpect(status().isUnauthorized());
		verifyNoInteractions(doctorProfileService);
	}

	@Test
	void anAdminGets403() throws Exception {
		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"hidden\":true}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		verifyNoInteractions(doctorProfileService);
	}

	@Test
	void everyKindOfMemberListsADoctorsArticlesAfterTheProfileCheck() throws Exception {
		UUID tag = UUID.randomUUID();
		when(articleService.listByAuthor(any(), eq(DOCTOR), eq(tag), any(CursorQuery.class)))
			.thenReturn(new CursorPaginationResponse<>(java.util.List.of(), 20, null, false, null));

		for (Role role : new Role[] { Role.NORMAL_USER, Role.VERIFIED_DOCTOR, Role.ADMIN }) {
			mvc.perform(get("/api/v1/doctors/" + DOCTOR + "/articles").param("tagId", tag.toString()).with(as(ME, role)))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"));
			verify(doctorProfileService).requireViewable(ME, role, DOCTOR);
		}
	}

	@Test
	void aProfileThatCannotBeSeenGives404AndNoArticles() throws Exception {
		org.mockito.Mockito.doThrow(AppException.notFound())
			.when(doctorProfileService)
			.requireViewable(any(), any(), eq(DOCTOR));

		mvc.perform(get("/api/v1/doctors/" + DOCTOR + "/articles").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		verifyNoInteractions(articleService);
	}

}
