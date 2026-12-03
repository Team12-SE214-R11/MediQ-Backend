package com.mediq.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Verifies SecurityFilterChain public routes, RBAC enforcement, CORS and RFC-7807 security error responses. */
@WebMvcTest(controllers = SecurityConfigWebTest.ProbeController.class)
@Import({ SecurityConfig.class, SecurityConfigWebTest.ProbeController.class })
class SecurityConfigWebTest {

	@Autowired
	private MockMvc mvc;

	@Test
	void publicAuthAndImageRoutesDoNotRequireToken() throws Exception {
		mvc.perform(post("/api/v1/auth/login")).andExpect(status().isOk());
		mvc.perform(post("/api/v1/auth/register")).andExpect(status().isOk());
		mvc.perform(get("/api/v1/images/sample.webp")).andExpect(status().isOk());
	}

	@Test
	void authenticatedAuthAndBusinessRoutesRejectAnonymousWithUnauthenticatedEnvelope() throws Exception {
		mvc.perform(post("/api/v1/auth/logout"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.status").value(401))
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
			.andExpect(jsonPath("$.errors").isEmpty());

		mvc.perform(get("/api/v1/probe/protected"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void postImagesRequiresAuthenticationEvenThoughGetImagesIsPublic() throws Exception {
		mvc.perform(post("/api/v1/images"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void rbacAllowsMatchingRolesAndReturnsRoleNotAllowedOtherwise() throws Exception {
		mvc.perform(get("/api/v1/probe/doctor-only").with(user("u1").roles("NORMAL_USER")))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.status").value(403))
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(get("/api/v1/probe/doctor-only").with(user("d1").roles("VERIFIED_DOCTOR")))
			.andExpect(status().isOk());

		mvc.perform(get("/api/v1/probe/admin-only").with(user("d1").roles("VERIFIED_DOCTOR")))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(get("/api/v1/probe/admin-only").with(user("a1").roles("ADMIN"))).andExpect(status().isOk());
	}

	@Test
	void corsAllowsConfiguredViteOriginWithCredentials() throws Exception {
		mvc.perform(options("/api/v1/auth/login").header(HttpHeaders.ORIGIN, "http://localhost:5173")
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
			.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
	}

	@RestController
	static class ProbeController {

		@PostMapping("/auth/login")
		String login() {
			return "ok";
		}

		@PostMapping("/auth/register")
		String register() {
			return "ok";
		}

		@PostMapping("/auth/logout")
		String logout() {
			return "ok";
		}

		@GetMapping("/images/sample.webp")
		String publicImage() {
			return "ok";
		}

		@PostMapping("/images")
		String uploadImage() {
			return "ok";
		}

		@GetMapping("/probe/protected")
		String protectedEndpoint() {
			return "ok";
		}

		@GetMapping("/probe/doctor-only")
		@PreAuthorize("hasRole('VERIFIED_DOCTOR')")
		String doctorOnly() {
			return "ok";
		}

		@GetMapping("/probe/admin-only")
		@PreAuthorize("hasRole('ADMIN')")
		String adminOnly() {
			return "ok";
		}

	}

}
