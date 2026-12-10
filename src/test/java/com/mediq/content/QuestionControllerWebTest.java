package com.mediq.content;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.content.dto.QuestionDetail;
import com.mediq.content.entity.ContentStatus;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.OwnershipChecker;
import com.mediq.security.RefreshCookieFactory;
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

@WebMvcTest(controllers = QuestionController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class QuestionControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID QUESTION_ID = UUID.fromString("a1b2c3d4-e5f6-4a8b-9c0d-1e2f3a4b5c6d");
	private static final String BODY = "{\"title\":\"Đau bụng\",\"body\":\"Nội dung\",\"tagIds\":[\"%s\"]}"
		.formatted(UUID.randomUUID());

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private QuestionService questionService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@MockitoBean
	private OwnershipChecker ownershipChecker;

	@BeforeEach
	void stubActiveAccountLookup() {
		when(ownershipChecker.supports("QUESTION")).thenReturn(true);
		when(ownershipChecker.findOwnerId(QUESTION_ID)).thenReturn(Optional.of(ME));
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

	private static QuestionDetail detail() {
		return new QuestionDetail(QUESTION_ID, "Đau bụng", "Nội dung", ContentStatus.ACTIVE,
				new AuthorSummary(ME, "nguyen_duy", "Nguyễn Duy", null, false), List.of(), List.of(), 0, 1, false,
				false, Instant.parse("2026-12-08T03:00:00Z"), null);
	}

	@Test
	void theFeedIsForMembersOnlyAndKeepsNullCursorOnTheLastPage() throws Exception {
		when(questionService.list(any(), any(), any()))
			.thenReturn(new CursorPaginationResponse<>(List.of(), 20, null, false, null));

		mvc.perform(get("/api/v1/questions")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/questions").with(as(ME, Role.ADMIN)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		mvc.perform(get("/api/v1/questions").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items").isEmpty())
			.andExpect(jsonPath("$.nextCursor").value((Object) null))
			.andExpect(jsonPath("$.hasMore").value(false));
	}

	@Test
	void creatingReturns201WithTheDetail() throws Exception {
		when(questionService.create(any(), any())).thenReturn(detail());

		mvc.perform(post("/api/v1/questions").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content(BODY))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(QUESTION_ID.toString()))
			.andExpect(jsonPath("$.revisionCount").value(1))
			.andExpect(jsonPath("$.edited").value(false))
			.andExpect(jsonPath("$.updatedAt").value((Object) null));
	}

	@Test
	void anEmptyTagListIsRejectedBeforeTheService() throws Exception {
		mvc.perform(post("/api/v1/questions").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"title\":\"t\",\"body\":\"b\",\"tagIds\":[]}"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verifyNoInteractions(questionService);
	}

	@Test
	void anAdminMayReadOneQuestionButNotWriteOrDelete() throws Exception {
		when(questionService.get(any(), any())).thenReturn(detail());

		mvc.perform(get("/api/v1/questions/" + QUESTION_ID).with(as(ME, Role.ADMIN))).andExpect(status().isOk());
		mvc.perform(delete("/api/v1/questions/" + QUESTION_ID).with(as(ME, Role.ADMIN)))
			.andExpect(status().isForbidden());
	}

	@Test
	void deletingReturns204() throws Exception {
		mvc.perform(delete("/api/v1/questions/" + QUESTION_ID).with(as(ME, Role.VERIFIED_DOCTOR)))
			.andExpect(status().isNoContent());
		verify(questionService).delete(ME, QUESTION_ID);
	}

	@Test
	void anotherAuthorGets403NotOwnerBeforeTheServiceRuns() throws Exception {
		UUID stranger = UUID.fromString("0f9a3a7e-4b1d-4a63-9d3c-0d9a3a7e4b1d");

		mvc.perform(delete("/api/v1/questions/" + QUESTION_ID).with(as(stranger, Role.NORMAL_USER)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("NOT_OWNER"));
		mvc.perform(put("/api/v1/questions/" + QUESTION_ID).with(as(stranger, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content(BODY))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("NOT_OWNER"));
		verify(questionService, never()).delete(any(), any());
		verify(questionService, never()).edit(any(), any(), any());
	}

	@Test
	void aMissingOrDeletedResourceGets404() throws Exception {
		when(ownershipChecker.findOwnerId(QUESTION_ID)).thenReturn(Optional.empty());

		mvc.perform(delete("/api/v1/questions/" + QUESTION_ID).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		verifyNoInteractions(questionService);
	}

}
