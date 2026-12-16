package com.mediq.verification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = LicenseFileController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class LicenseFileControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID FILE = UUID.fromString("0a1b2c3d-1111-4222-8333-444455556666");
	private static final String URL = "/api/v1/verification-requests/files/" + FILE;

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private LicenseFileService licenseFileService;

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
	void everyKindOfMemberGetsTheBytesWithPrivateHeaders() throws Exception {
		byte[] png = { (byte) 0x89, 'P', 'N', 'G' };
		for (Role role : new Role[] { Role.NORMAL_USER, Role.VERIFIED_DOCTOR, Role.ADMIN }) {
			when(licenseFileService.read(ME, role, FILE, 1900000000L, "sig"))
				.thenReturn(new LicenseFileService.Content(png, "image/png"));

			mvc.perform(get(URL).param("expires", "1900000000").param("signature", "sig").with(as(ME, role)))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Content-Type", "image/png"))
				.andExpect(content().bytes(png));
		}
	}

	@Test
	void aGuestIsRefused() throws Exception {
		mvc.perform(get(URL).param("expires", "1900000000").param("signature", "sig"))
			.andExpect(status().isUnauthorized());
		verifyNoInteractions(licenseFileService);
	}

	@Test
	void aMissingOrMalformedParameterIsA422BeforeTheService() throws Exception {
		mvc.perform(get(URL).param("signature", "sig").with(as(ME, Role.ADMIN))).andExpect(status().isUnprocessableEntity());
		mvc.perform(get(URL).param("expires", "1900000000").with(as(ME, Role.ADMIN)))
			.andExpect(status().isUnprocessableEntity());
		mvc.perform(get(URL).param("expires", "soon").param("signature", "sig").with(as(ME, Role.ADMIN)))
			.andExpect(status().isUnprocessableEntity());
		mvc.perform(get("/api/v1/verification-requests/files/not-a-uuid").param("expires", "1900000000")
			.param("signature", "sig")
			.with(as(ME, Role.ADMIN))).andExpect(status().isUnprocessableEntity());
		verifyNoInteractions(licenseFileService);
	}

	@Test
	void everyRefusalOfTheServiceIsA404() throws Exception {
		when(licenseFileService.read(eq(ME), any(), eq(FILE), anyLong(), anyString())).thenThrow(AppException.notFound());

		mvc.perform(get(URL).param("expires", "1").param("signature", "forged").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isNotFound());
		verify(licenseFileService).read(ME, Role.NORMAL_USER, FILE, 1L, "forged");
	}

}
