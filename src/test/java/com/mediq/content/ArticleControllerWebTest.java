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
import com.mediq.content.dto.ArticleDetail;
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

@WebMvcTest(controllers = ArticleController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class ArticleControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID ARTICLE_ID = UUID.fromString("f1e2d3c4-b5a6-4980-8a2b-3c4d5e6f7a8b");
	private static final String BODY = "{\"title\":\"Tăng huyết áp\",\"body\":\"Nội dung\",\"tagIds\":[\"%s\"]}"
		.formatted(UUID.randomUUID());

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ArticleService articleService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@MockitoBean
	private OwnershipChecker ownershipChecker;

	@BeforeEach
	void stubActiveAccountLookup() {
		when(ownershipChecker.supports("ARTICLE")).thenReturn(true);
		when(ownershipChecker.findOwnerId(ARTICLE_ID)).thenReturn(Optional.of(ME));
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

	private static ArticleDetail detail() {
		return new ArticleDetail(ARTICLE_ID, "Tăng huyết áp", "Nội dung", ContentStatus.ACTIVE,
				new AuthorSummary(ME, "bs_lan", "BS Lan", null, true), "Tim mạch", List.of(), List.of(), 0, 0, 0,
				MyVote.NONE, 0, 1, false, false, Instant.parse("2026-12-08T03:00:00Z"), null);
	}

	@Test
	void aNormalUserCannotPublishAnArticle() throws Exception {
		mvc.perform(post("/api/v1/articles").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content(BODY))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		verifyNoInteractions(articleService);
	}

	@Test
	void aVerifiedDoctorPublishesAndGetsTheSpecialtyBack() throws Exception {
		when(articleService.create(any(), any())).thenReturn(detail());

		mvc.perform(post("/api/v1/articles").with(as(ME, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content(BODY))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.authorSpecialty").value("Tim mạch"))
			.andExpect(jsonPath("$.myVote").value("NONE"))
			.andExpect(jsonPath("$.author.verifiedDoctor").value(true));
	}

	@Test
	void aMemberReadsOneArticleButAnAdminOnlyReads() throws Exception {
		when(articleService.get(any(), any())).thenReturn(detail());

		mvc.perform(get("/api/v1/articles/" + ARTICLE_ID).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk());
		mvc.perform(delete("/api/v1/articles/" + ARTICLE_ID).with(as(ME, Role.ADMIN)))
			.andExpect(status().isForbidden());
		mvc.perform(delete("/api/v1/articles/" + ARTICLE_ID).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isForbidden());
	}

	@Test
	void aDoctorDeletesWith204() throws Exception {
		mvc.perform(delete("/api/v1/articles/" + ARTICLE_ID).with(as(ME, Role.VERIFIED_DOCTOR)))
			.andExpect(status().isNoContent());
		verify(articleService).delete(ME, ARTICLE_ID);
	}

	@Test
	void anotherAuthorGets403NotOwnerBeforeTheServiceRuns() throws Exception {
		UUID stranger = UUID.fromString("0f9a3a7e-4b1d-4a63-9d3c-0d9a3a7e4b1d");

		mvc.perform(delete("/api/v1/articles/" + ARTICLE_ID).with(as(stranger, Role.VERIFIED_DOCTOR)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("NOT_OWNER"));
		mvc.perform(put("/api/v1/articles/" + ARTICLE_ID).with(as(stranger, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content(BODY))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("NOT_OWNER"));
		verify(articleService, never()).delete(any(), any());
		verify(articleService, never()).edit(any(), any(), any());
	}

	@Test
	void aMissingOrDeletedResourceGets404() throws Exception {
		when(ownershipChecker.findOwnerId(ARTICLE_ID)).thenReturn(Optional.empty());

		mvc.perform(delete("/api/v1/articles/" + ARTICLE_ID).with(as(ME, Role.VERIFIED_DOCTOR)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		verifyNoInteractions(articleService);
	}

}
