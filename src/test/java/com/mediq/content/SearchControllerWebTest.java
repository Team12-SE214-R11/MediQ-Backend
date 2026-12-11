package com.mediq.content;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.SearchHit;
import com.mediq.content.dto.TagContentItem;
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

@WebMvcTest(controllers = SearchController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class SearchControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@MockitoBean
	private GlobalSearchService searchService;

	@Autowired
	private MockMvc mvc;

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

	private static PaginationResponse<SearchHit> empty() {
		return new PaginationResponse<>(List.of(), 1, 20, 0, 0);
	}

	@Test
	void aMemberSearchesAllCategoriesByDefault() throws Exception {
		when(searchService.search(eq("tang huyet ap"), eq(SearchCategory.ALL), any(PageQuery.class)))
			.thenReturn(empty());

		mvc.perform(get("/api/v1/search").param("q", "  tang huyet ap ").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalItems").value(0));
		verify(searchService).search(eq("tang huyet ap"), eq(SearchCategory.ALL), any(PageQuery.class));
	}

	@Test
	void theCategoryFilterIsPassedOn() throws Exception {
		when(searchService.search(eq("lan"), eq(SearchCategory.DOCTORS), any(PageQuery.class))).thenReturn(empty());

		mvc.perform(get("/api/v1/search").param("q", "lan").param("category", "DOCTORS")
			.with(as(ME, Role.VERIFIED_DOCTOR))).andExpect(status().isOk());
	}

	@Test
	void usersIsAKnownCategory() throws Exception {
		when(searchService.search(eq("minh"), eq(SearchCategory.USERS), any(PageQuery.class))).thenReturn(empty());

		mvc.perform(get("/api/v1/search").param("q", "minh").param("category", "USERS")
			.with(as(ME, Role.NORMAL_USER))).andExpect(status().isOk());
	}

	@Test
	void aKeywordOfTwoHundredCharactersIsAccepted() throws Exception {
		String q = "x".repeat(200);
		when(searchService.search(eq(q), eq(SearchCategory.ALL), any(PageQuery.class))).thenReturn(empty());

		mvc.perform(get("/api/v1/search").param("q", q).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk());
	}

	@Test
	void aMissingBlankOrTooLongKeywordIsRejectedBeforeTheService() throws Exception {
		mvc.perform(get("/api/v1/search").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isUnprocessableEntity());
		mvc.perform(get("/api/v1/search").param("q", "   ").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isUnprocessableEntity());
		mvc.perform(get("/api/v1/search").param("q", "x".repeat(201)).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isUnprocessableEntity());
		verifyNoInteractions(searchService);
	}

	@Test
	void anUnknownCategoryIsRejected() throws Exception {
		mvc.perform(get("/api/v1/search").param("q", "lan").param("category", "BOGUS")
			.with(as(ME, Role.NORMAL_USER))).andExpect(status().isUnprocessableEntity());
		verifyNoInteractions(searchService);
	}

	@Test
	void anAdminCannotSearch() throws Exception {
		mvc.perform(get("/api/v1/search").param("q", "lan").with(as(ME, Role.ADMIN)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		verifyNoInteractions(searchService);
	}

}
