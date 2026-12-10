package com.mediq.verification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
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
		when(doctorProfileService.setHidden(ME, true))
			.thenReturn(new VisibilityResponse(true, "v1.0", Instant.parse("2026-11-20T10:00:00Z")));

		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"hidden\":true}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.hidden").value(true))
			.andExpect(jsonPath("$.consentVersion").value("v1.0"))
			.andExpect(jsonPath("$.consentedAt").value("2026-11-20T10:00:00Z"));
		verify(doctorProfileService).setHidden(ME, true);
	}

	@Test
	void aRevokedDoctorWhoIsNowANormalUserReachesTheService() throws Exception {
		when(doctorProfileService.setHidden(ME, false))
			.thenReturn(new VisibilityResponse(false, "v1.0", Instant.parse("2026-11-20T10:00:00Z")));

		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"hidden\":false,\"consentAccepted\":true}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.hidden").value(false));
		verify(doctorProfileService).setHidden(ME, false);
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
	void anAdminGets403() throws Exception {
		mvc.perform(put("/api/v1/doctors/me/visibility").with(as(ME, Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"hidden\":true}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		verifyNoInteractions(doctorProfileService);
	}

}
