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
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.dto.SearchHit;
import com.mediq.content.dto.TagContentsResponse;
import com.mediq.content.dto.TagSummary;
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

@WebMvcTest(controllers = TagController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class TagControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");
	private static final UUID TAG_ID = UUID.fromString("b8f72922-38e5-4a62-a567-93e506929c41");

	@MockitoBean
	private TagService tagService;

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

	@Test
	void aMemberReadsTheContentsOfATag() throws Exception {
		when(tagService.contents(eq(ME), eq(TAG_ID), eq(TagContentFilter.ALL), any()))
			.thenReturn(new TagContentsResponse(new TagSummary(TAG_ID, "Tim mạch"), List.of(), 20, null, false, null));

		mvc.perform(get("/api/v1/tags/" + TAG_ID + "/contents").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.tag.id").value(TAG_ID.toString()))
			.andExpect(jsonPath("$.tag.name").value("Tim mạch"))
			.andExpect(jsonPath("$.hasMore").value(false))
			.andExpect(jsonPath("$.nextCursor").value(org.hamcrest.Matchers.nullValue()))
			.andExpect(jsonPath("$.totalItems").value(org.hamcrest.Matchers.nullValue()));
	}

	@Test
	void theContentTypeFilterIsPassedOn() throws Exception {
		when(tagService.contents(eq(ME), eq(TAG_ID), eq(TagContentFilter.ARTICLE), any()))
			.thenReturn(new TagContentsResponse(new TagSummary(TAG_ID, "Tim mạch"), List.of(), 20, null, false, null));

		mvc.perform(get("/api/v1/tags/" + TAG_ID + "/contents").param("contentType", "ARTICLE")
			.with(as(ME, Role.VERIFIED_DOCTOR))).andExpect(status().isOk());
		verify(tagService).contents(eq(ME), eq(TAG_ID), eq(TagContentFilter.ARTICLE), any());
	}

	@Test
	void anUnknownContentTypeIsRejected() throws Exception {
		mvc.perform(get("/api/v1/tags/" + TAG_ID + "/contents").param("contentType", "COMMENT")
			.with(as(ME, Role.NORMAL_USER))).andExpect(status().isUnprocessableEntity());
		verifyNoInteractions(tagService);
	}

	@Test
	void aTooLargePageSizeIsRejected() throws Exception {
		mvc.perform(get("/api/v1/tags/" + TAG_ID + "/contents").param("size", "21")
			.with(as(ME, Role.NORMAL_USER))).andExpect(status().isUnprocessableEntity());
		verifyNoInteractions(tagService);
	}

	@Test
	void anAdminReadsTheTagListButNotTheFeed() throws Exception {
		when(tagService.list(any(), any()))
			.thenReturn(new PaginationResponse<>(List.of(), 1, 20, 0, 0));

		mvc.perform(get("/api/v1/tags").with(as(ME, Role.ADMIN))).andExpect(status().isOk());
		mvc.perform(get("/api/v1/tags/" + TAG_ID + "/contents").with(as(ME, Role.ADMIN)))
			.andExpect(status().isForbidden());
	}

}
