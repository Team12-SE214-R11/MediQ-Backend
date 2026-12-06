package com.mediq.user;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.dto.AdminProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AdminProfileController.class)
@Import(SecurityConfig.class)
class AdminProfileControllerWebTest {

	private static final UUID ADMIN = UUID.fromString("a1b2c3d4-e5f6-4a8b-9c0d-1e2f3a4b5c6d");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private UserProfileService userProfileService;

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
	void adminGetsOwnProfileWithoutEmail() throws Exception {
		when(userProfileService.getAdminProfile(ADMIN)).thenReturn(new AdminProfile(ADMIN, "admin", "Quản trị MediQ"));

		mvc.perform(get("/api/v1/admin/me").with(as(ADMIN, Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(ADMIN.toString()))
			.andExpect(jsonPath("$.username").value("admin"))
			.andExpect(jsonPath("$.displayName").value("Quản trị MediQ"))
			.andExpect(jsonPath("$.email").doesNotExist());
	}

	@Test
	void anonymousIsUnauthorizedAndMembersAreForbidden() throws Exception {
		mvc.perform(get("/api/v1/admin/me")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/admin/me").with(as(UUID.randomUUID(), Role.NORMAL_USER)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(userProfileService);
	}

}
