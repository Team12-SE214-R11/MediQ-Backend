package com.mediq.audit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.audit.dto.AuditLogSummary;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AdminAuditLogController.class)
@Import(SecurityConfig.class)
class AdminAuditLogControllerWebTest {

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AuditLogService auditLogService;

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
	void rejectsAnonymousAndNonAdminCallers() throws Exception {
		mvc.perform(get("/api/v1/admin/audit-logs"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		mvc.perform(get("/api/v1/admin/audit-logs").with(bearerFor(Role.NORMAL_USER)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(get("/api/v1/admin/audit-logs").with(bearerFor(Role.VERIFIED_DOCTOR)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(auditLogService);
	}

	@Test
	void listsAuditLogsForAdminAndExcludesIpAddress() throws Exception {
		UUID entryId = UUID.randomUUID();
		UUID actorId = UUID.randomUUID();
		UUID targetId = UUID.randomUUID();
		AuditLogSummary item = new AuditLogSummary(entryId, actorId, "admin", "SUSPEND", "ACCOUNT", targetId,
				Map.of("days", 7, "reason", "Policy violation"), Instant.parse("2026-12-06T03:00:00Z"));
		when(auditLogService.listAuditLogs(new PageQuery(1, 20)))
			.thenReturn(new PaginationResponse<>(List.of(item), 1, 20, 1, 1));

		mvc.perform(get("/api/v1/admin/audit-logs").with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].id").value(entryId.toString()))
			.andExpect(jsonPath("$.items[0].actorUsername").value("admin"))
			.andExpect(jsonPath("$.items[0].action").value("SUSPEND"))
			.andExpect(jsonPath("$.items[0].metadata.days").value(7))
			.andExpect(jsonPath("$.items[0].ipAddress").doesNotExist())
			.andExpect(jsonPath("$.page").value(1))
			.andExpect(jsonPath("$.size").value(20))
			.andExpect(jsonPath("$.totalItems").value(1))
			.andExpect(jsonPath("$.totalPages").value(1));

		verify(auditLogService).listAuditLogs(new PageQuery(1, 20));
	}

	@Test
	void validatesPaginationBoundsWith422() throws Exception {
		mvc.perform(get("/api/v1/admin/audit-logs?page=0").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value("page"))
			.andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));

		mvc.perform(get("/api/v1/admin/audit-logs?size=21").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value("size"))
			.andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));

		mvc.perform(get("/api/v1/admin/audit-logs?page=abc").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value("page"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));

		verifyNoInteractions(auditLogService);
	}

	private static JwtRequestPostProcessor bearerFor(Role role) {
		Instant now = Instant.now();
		return jwt()
			.jwt(builder -> builder.subject(UUID.randomUUID().toString())
				.jti(UUID.randomUUID().toString())
				.issuedAt(now)
				.expiresAt(now.plusSeconds(300))
				.claim(JwtTokenProvider.CLAIM_TOKEN_TYPE, JwtTokenProvider.TOKEN_TYPE_ACCESS)
				.claim(JwtTokenProvider.CLAIM_STATUS, "ACTIVE")
				.claim(JwtTokenProvider.CLAIM_ROLE, role.name()))
			.authorities(new SimpleGrantedAuthority("ROLE_" + role.name()));
	}

}
