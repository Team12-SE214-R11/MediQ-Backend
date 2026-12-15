package com.mediq.moderation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.moderation.dto.AdminAccountDetail;
import com.mediq.moderation.dto.AdminAccountSummary;
import com.mediq.moderation.dto.SuspendedAccountResponse;
import com.mediq.moderation.dto.UnsuspendedAccountResponse;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.AccountStatus;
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

@WebMvcTest(controllers = AdminAccountController.class)
@Import(SecurityConfig.class)
class AdminAccountControllerWebTest {

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AdminAccountService adminAccountService;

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
	void rejectsAnonymousAndNonAdminCallers() throws Exception {
		UUID targetId = UUID.randomUUID();

		mvc.perform(get("/api/v1/admin/accounts"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		mvc.perform(get("/api/v1/admin/accounts").with(bearerFor(Role.NORMAL_USER)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", targetId)
			.with(bearerFor(Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":7}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(adminAccountService);
	}

	@Test
	void listsAccountsAndValidatesPaginationBounds() throws Exception {
		UUID accountId = UUID.randomUUID();
		AdminAccountSummary item = new AdminAccountSummary(accountId, "Nguyen Van Lan", "nguyenvanlan",
				Role.NORMAL_USER, AccountStatus.ACTIVE);
		when(adminAccountService.listAccounts(new PageQuery(1, 20)))
			.thenReturn(new PaginationResponse<>(List.of(item), 1, 20, 1, 1));

		mvc.perform(get("/api/v1/admin/accounts").with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].id").value(accountId.toString()))
			.andExpect(jsonPath("$.items[0].username").value("nguyenvanlan"))
			.andExpect(jsonPath("$.items[0].role").value("NORMAL_USER"))
			.andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
			.andExpect(jsonPath("$.page").value(1))
			.andExpect(jsonPath("$.size").value(20));

		mvc.perform(get("/api/v1/admin/accounts?page=0").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("page"))
			.andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));

		mvc.perform(get("/api/v1/admin/accounts?size=21").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("size"))
			.andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));
	}

	@Test
	void getsAccountDetailAndValidatesUuidFormat() throws Exception {
		UUID targetId = UUID.randomUUID();
		when(adminAccountService.getAccountDetail(targetId))
			.thenReturn(new AdminAccountDetail(targetId, "Nguyen Van Lan", "nguyenvanlan", Role.NORMAL_USER,
					AccountStatus.ACTIVE, "lan@example.test", Instant.parse("2026-10-01T08:00:00Z"), null, null));

		mvc.perform(get("/api/v1/admin/accounts/{id}", targetId).with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(targetId.toString()))
			.andExpect(jsonPath("$.email").value("lan@example.test"))
			.andExpect(jsonPath("$.suspendedUntil").doesNotExist());

		mvc.perform(get("/api/v1/admin/accounts/not-a-uuid").with(bearerFor(Role.ADMIN)))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("userId"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
	}

	@Test
	void validatesSuspendPayloadAndDelegatesValidRequests() throws Exception {
		UUID targetId = UUID.randomUUID();
		Instant until = Instant.parse("2026-12-13T00:00:00Z");

		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", targetId)
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("days"))
			.andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));

		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", targetId)
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":366}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("days"))
			.andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));

		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", targetId)
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":7,\"extra\":true}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("extra"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));

		String longReason = "a".repeat(1001);
		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", targetId)
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":7,\"reason\":\"" + longReason + "\"}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.errors[0].field").value("reason"))
			.andExpect(jsonPath("$.errors[0].code").value("MAX_LENGTH_EXCEEDED"));

		when(adminAccountService.suspendAccount(eq(adminId), eq(targetId), eq(7), eq("Policy violation"), any()))
			.thenReturn(new SuspendedAccountResponse(targetId, AccountStatus.SUSPENDED, until));

		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", targetId)
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":7,\"reason\":\"  Policy violation  \"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SUSPENDED"))
			.andExpect(jsonPath("$.suspendedUntil").value(until.toString()));

		when(adminAccountService.suspendAccount(eq(adminId), eq(targetId), isNull(), isNull(), any()))
			.thenReturn(new SuspendedAccountResponse(targetId, AccountStatus.SUSPENDED, null));

		mvc.perform(post("/api/v1/admin/accounts/{id}/suspend", targetId)
			.with(bearerFor(Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"days\":null}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SUSPENDED"))
			.andExpect(jsonPath("$.suspendedUntil").isEmpty());
	}

	@Test
	void unsuspendsAccountForAdmin() throws Exception {
		UUID targetId = UUID.randomUUID();
		when(adminAccountService.unsuspendAccount(eq(adminId), eq(targetId), any()))
			.thenReturn(new UnsuspendedAccountResponse(targetId, AccountStatus.ACTIVE, null));

		mvc.perform(post("/api/v1/admin/accounts/{id}/unsuspend", targetId).with(bearerFor(Role.ADMIN)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(targetId.toString()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.suspendedUntil").isEmpty());

		verify(adminAccountService).unsuspendAccount(eq(adminId), eq(targetId), any());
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
