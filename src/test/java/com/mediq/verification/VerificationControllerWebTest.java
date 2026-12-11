package com.mediq.verification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.verification.dto.OwnVerificationStatus;
import com.mediq.verification.dto.SubmissionResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

@WebMvcTest(controllers = VerificationController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class VerificationControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private VerificationService verificationService;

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

	private static MockMultipartHttpServletRequestBuilder form(String path) {
		return multipart(path).file(new MockMultipartFile("certificateFiles", "cchn.png", "image/png", new byte[] { 1 }))
			.param("licenseNumber", "012345")
			.param("specialty", "Tim mạch")
			.param("professionalTitle", "Bác sĩ")
			.param("workplace", "Bệnh viện")
			.param("practiceStartYear", "2016")
			.param("consentAccepted", "true");
	}

	@Test
	void aNormalUserSubmitsAndGets201() throws Exception {
		UUID requestId = UUID.randomUUID();
		when(verificationService.submit(eq(ME), eq(VerificationType.NEW), any()))
			.thenReturn(new SubmissionResult(requestId, VerificationType.NEW, VerificationStatus.PENDING,
					Instant.parse("2026-12-08T03:00:00Z"), Instant.parse("2026-12-08T03:00:00Z"), "v1.0", "ok"));

		mvc.perform(form("/api/v1/verification-requests").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.requestId").value(requestId.toString()))
			.andExpect(jsonPath("$.status").value("PENDING"))
			.andExpect(jsonPath("$.consentVersion").value("v1.0"));
	}

	@Test
	void eachSubmissionEndpointKeepsItsRole() throws Exception {
		mvc.perform(form("/api/v1/verification-requests").with(as(ME, Role.VERIFIED_DOCTOR)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		mvc.perform(form("/api/v1/verification-requests/resubmissions").with(as(ME, Role.ADMIN)))
			.andExpect(status().isForbidden());
		mvc.perform(form("/api/v1/verification-requests/updates").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isForbidden());
		verifyNoInteractions(verificationService);
	}

	@Test
	void theStatusIsNeverCached() throws Exception {
		when(verificationService.getOwnStatus(ME)).thenReturn(new OwnVerificationStatus(false, null));

		mvc.perform(get("/api/v1/verification-requests/status").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(jsonPath("$.hasPending").value(false))
			.andExpect(jsonPath("$.latestRequest").value((Object) null));
	}

	@Test
	void historyPassesTheCallerRoleAndTheRequestedAccount() throws Exception {
		UUID other = UUID.randomUUID();
		when(verificationService.getHistory(eq(ME), eq(Role.ADMIN), eq(other), any(PageQuery.class)))
			.thenReturn(new PaginationResponse<>(List.of(), 1, 20, 0, 0));

		mvc.perform(get("/api/v1/verification-requests/history").param("accountId", other.toString())
			.with(as(ME, Role.ADMIN))).andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
		verify(verificationService).getHistory(eq(ME), eq(Role.ADMIN), eq(other), any(PageQuery.class));
	}

}
