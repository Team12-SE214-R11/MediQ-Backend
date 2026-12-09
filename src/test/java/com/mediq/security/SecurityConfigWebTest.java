package com.mediq.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import java.util.Optional;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

/** Verifies SecurityFilterChain public routes, RBAC enforcement, CORS and RFC-7807 security error responses. */
@WebMvcTest(controllers = SecurityConfigWebTest.ProbeController.class)
@Import({ SecurityConfig.class, JwtTokenProvider.class, SecurityConfigWebTest.ProbeController.class })
class SecurityConfigWebTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private JwtEncoder jwtEncoder;

	@Autowired
	private SecurityProperties securityProperties;

	@Autowired
	private Clock clock;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@BeforeEach
	void stubActiveAccountLookup() {
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	@Test
	void publicAuthAndImageRoutesDoNotRequireToken() throws Exception {
		mvc.perform(post("/api/v1/auth/login")).andExpect(status().isOk());
		mvc.perform(post("/api/v1/auth/register")).andExpect(status().isOk());
		mvc.perform(get("/api/v1/images/sample.webp")).andExpect(status().isOk());
	}

	@Test
	void authenticatedAuthAndBusinessRoutesRejectAnonymousWithUnauthenticatedEnvelope() throws Exception {
		mvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.ORIGIN, "http://localhost:5173"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.status").value(401))
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
			.andExpect(jsonPath("$.errors").isEmpty());

		mvc.perform(get("/api/v1/probe/protected"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void cookieEndpointsRejectMissingOriginBeforeReachingController() throws Exception {
		String token = jwtTokenProvider.issueAccessToken(UUID.randomUUID(), Role.NORMAL_USER, "ACTIVE").token();

		mvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));

		mvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.header(HttpHeaders.ORIGIN, "http://localhost:5173")).andExpect(status().isOk());
	}

	@Test
	void realBearerJwtAuthenticatesRoleClaimsAndRejectsExpiredOrInvalidTokens() throws Exception {
		String doctorToken = jwtTokenProvider.issueAccessToken(UUID.randomUUID(), Role.VERIFIED_DOCTOR, "ACTIVE")
			.token();

		mvc.perform(get("/api/v1/probe/doctor-only").header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorToken))
			.andExpect(status().isOk());

		mvc.perform(get("/api/v1/probe/admin-only").header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorToken))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(get("/api/v1/probe/protected").header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

		Instant now = clock.instant();
		JwtTokenProvider pastIssuer = new JwtTokenProvider(jwtEncoder,
				new JwtConfig().jwtDecoder(new JwtConfig().jwtSigningKey(securityProperties),
						Clock.fixed(now, ZoneOffset.UTC)),
				securityProperties, Clock.fixed(now.minus(Duration.ofMinutes(16)), ZoneOffset.UTC));
		String expiredToken = pastIssuer.issueAccessToken(UUID.randomUUID(), Role.NORMAL_USER, "ACTIVE").token();

		mvc.perform(get("/api/v1/probe/protected").header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
	}

	@Test
	void postImagesRequiresAnAllowedRole() throws Exception {
		mvc.perform(post("/api/v1/images"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		mvc.perform(post("/api/v1/images").with(user("admin").roles("ADMIN")))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		mvc.perform(post("/api/v1/images").with(user("member").roles("NORMAL_USER"))).andExpect(status().isOk());
		mvc.perform(post("/api/v1/images").with(user("doctor").roles("VERIFIED_DOCTOR"))).andExpect(status().isOk());
	}

	@Test
	void previewRemainsPrivateForGetAndHead() throws Exception {
		String preview = "/api/v1/images/812354e9-9582-46ee-b3aa-da4a9af2d674/preview/display";

		mvc.perform(get(preview)).andExpect(status().isUnauthorized());
		mvc.perform(head(preview)).andExpect(status().isUnauthorized());
		mvc.perform(get(preview).with(user("admin").roles("ADMIN")))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		mvc.perform(get(preview).with(user("member").roles("NORMAL_USER"))).andExpect(status().isOk());
		mvc.perform(head(preview).with(user("doctor").roles("VERIFIED_DOCTOR"))).andExpect(status().isOk());
	}

	@Test
	void publicContentMediaAllowsOnlyReadsWithoutAuthentication() throws Exception {
		String media = "/media/content/812354e9-9582-46ee-b3aa-da4a9af2d674/display.webp";

		// This slice has no media controller: a 404 confirms that anonymous reads reached Spring MVC.
		mvc.perform(get(media)).andExpect(status().isNotFound());
		mvc.perform(head(media)).andExpect(status().isNotFound());
		mvc.perform(post(media)).andExpect(status().isUnauthorized());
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

	@Test
	void publicAuthRefreshAndLoginIgnoreExpiredBearerTokenHeader() throws Exception {
		Instant now = clock.instant();
		JwtTokenProvider pastIssuer = new JwtTokenProvider(jwtEncoder,
				new JwtConfig().jwtDecoder(new JwtConfig().jwtSigningKey(securityProperties),
						Clock.fixed(now, ZoneOffset.UTC)),
				securityProperties, Clock.fixed(now.minus(Duration.ofMinutes(16)), ZoneOffset.UTC));
		String expiredToken = pastIssuer.issueAccessToken(UUID.randomUUID(), Role.NORMAL_USER, "ACTIVE").token();

		mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, "http://localhost:5173")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)).andExpect(status().isOk());

		mvc.perform(post("/api/v1/auth/login").header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
			.andExpect(status().isOk());
	}

	@Test
	void ownershipProbeEnforcesAuthRoleAndOwnershipErrorCodes() throws Exception {
		UUID ownedId = OwnershipProbeConfig.OWNED_QUESTION_ID;
		UUID missingId = UUID.randomUUID();
		String ownerToken = issueToken(OwnershipProbeConfig.OWNER_ID, Role.NORMAL_USER);
		String otherUserToken = issueToken(UUID.randomUUID(), Role.VERIFIED_DOCTOR);
		String adminToken = issueToken(UUID.randomUUID(), Role.ADMIN);

		mvc.perform(put("/api/v1/probe/questions/{id}", ownedId))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		mvc.perform(put("/api/v1/probe/questions/{id}", ownedId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(put("/api/v1/probe/questions/{id}", ownedId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + otherUserToken))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("NOT_OWNER"));

		mvc.perform(put("/api/v1/probe/questions/{id}", missingId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));

		mvc.perform(put("/api/v1/probe/questions/{id}", ownedId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
			.andExpect(status().isOk());
	}

	private String issueToken(UUID userId, Role role) {
		Instant now = clock.instant();
		JwtTokenProvider issuer = new JwtTokenProvider(jwtEncoder,
				new JwtConfig().jwtDecoder(new JwtConfig().jwtSigningKey(securityProperties), clock),
				securityProperties, Clock.fixed(now, ZoneOffset.UTC));
		return issuer.issueAccessToken(userId, role, "ACTIVE").token();
	}

	@RestController
	static class ProbeController {

		@PostMapping("/auth/login")
		String login() {
			return "ok";
		}

		@PostMapping("/auth/refresh")
		String refresh() {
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

		@GetMapping("/images/{id}/preview/{variant}")
		String previewImage() {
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

		@PutMapping("/probe/questions/{id}")
		@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR') and hasPermission(#id, 'Question', 'WRITE')")
		String editQuestion(@PathVariable UUID id) {
			return "ok";
		}

	}

	@TestConfiguration
	static class OwnershipProbeConfig {

		static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

		static final UUID OWNED_QUESTION_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

		@Bean
		OwnershipChecker probeQuestionOwnershipChecker() {
			return new OwnershipChecker() {
				@Override
				public boolean supports(String targetType) {
					return "Question".equals(targetType);
				}

				@Override
				public Optional<UUID> findOwnerId(UUID resourceId) {
					return OWNED_QUESTION_ID.equals(resourceId) ? Optional.of(OWNER_ID) : Optional.empty();
				}
			};
		}

	}

}
