package com.mediq.moderation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.moderation.dto.TagSummary;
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

@WebMvcTest(controllers = AdminTagController.class)
@Import(SecurityConfig.class)
class AdminTagControllerWebTest {

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AdminTagService adminTagService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	private UUID adminId;

	@BeforeEach
	void setUp() {
		adminId = UUID.randomUUID();
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	@Test
	void enforcesAdminRoleBeforeValidation() throws Exception {
		mvc.perform(post("/api/v1/admin/tags").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		mvc.perform(post("/api/v1/admin/tags")
			.with(bearerFor(Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(delete("/api/v1/admin/tags/{id}", UUID.randomUUID()).with(bearerFor(Role.VERIFIED_DOCTOR)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(adminTagService);
	}

	@Test
	void validatesCreateTagPayloadAndReturns201() throws Exception {
		mvc.perform(post("/api/v1/admin/tags")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("name"))
			.andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));

		mvc.perform(post("/api/v1/admin/tags")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"   \"}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("name"))
			.andExpect(jsonPath("$.errors[0].code").value("BLANK"));

		mvc.perform(post("/api/v1/admin/tags")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"" + "a".repeat(101) + "\"}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("name"))
			.andExpect(jsonPath("$.errors[0].code").value("MAX_LENGTH_EXCEEDED"));

		mvc.perform(post("/api/v1/admin/tags")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Tim mach\",\"extra\":1}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("extra"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));

		UUID tagId = UUID.randomUUID();
		when(adminTagService.createTag(eq(adminId), eq("Tim mạch"), any()))
			.thenReturn(new TagSummary(tagId, "Tim mạch"));

		mvc.perform(post("/api/v1/admin/tags")
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"  Tim mạch  \"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(tagId.toString()))
			.andExpect(jsonPath("$.name").value("Tim mạch"));
	}

	@Test
	void deletesTagAndValidatesUuidFormat() throws Exception {
		UUID tagId = UUID.randomUUID();

		mvc.perform(delete("/api/v1/admin/tags/{id}", tagId).with(bearerFor(Role.ADMIN)))
			.andExpect(status().isNoContent());

		verify(adminTagService).deleteTag(eq(adminId), eq(tagId), any());

		mvc.perform(delete("/api/v1/admin/tags/bad-uuid").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("tagId"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
	}

	private JwtRequestPostProcessor bearerFor(Role role) {
		Instant now = Instant.now();
		UUID subject = role == Role.ADMIN ? adminId : UUID.randomUUID();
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
