package com.mediq.social;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.social.dto.VoteResponse;
import com.mediq.social.entity.Vote.State;
import com.mediq.social.entity.Vote.TargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = VoteController.class)
@Import(SecurityConfig.class)
class VoteControllerWebTest {

	private static final UUID MEMBER = UUID.fromString("10000000-0000-4000-8000-000000000001");
	private static final UUID TARGET = UUID.fromString("10000000-0000-4000-8000-000000000002");
	private static final String ARTICLE_PATH = "/api/v1/articles/" + TARGET + "/vote";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private VoteService votes;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@BeforeEach
	void stubActiveAccount() {
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	@ParameterizedTest
	@CsvSource({ "articles, ARTICLE, NORMAL_USER", "comments, COMMENT, VERIFIED_DOCTOR" })
	void authenticatedMemberSetsVoteAndReceivesUpdatedTotals(String resource, TargetType type, Role role) throws Exception {
		when(votes.setVote(MEMBER, type, TARGET, State.DOWNVOTE)).thenReturn(new VoteResponse(2, 4, -2, State.DOWNVOTE));

		mvc.perform(put("/api/v1/" + resource + "/" + TARGET + "/vote").with(as(role))
			.contentType(MediaType.APPLICATION_JSON).content("{\"state\":\" DOWNVOTE \"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.upvoteCount").value(2))
			.andExpect(jsonPath("$.downvoteCount").value(4))
			.andExpect(jsonPath("$.score").value(-2))
			.andExpect(jsonPath("$.myVote").value("DOWNVOTE"));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			{} | state | REQUIRED
			{"state":"YES"} | state | INVALID_FORMAT
			{"state":1} | state | INVALID_FORMAT
			{"state":"NONE","score":5} | score | INVALID_FORMAT
			""")
	void rejectsInvalidVoteBodiesWithoutCallingTheService(String body, String field, String code) throws Exception {
		mvc.perform(put(ARTICLE_PATH).with(as(Role.NORMAL_USER)).contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value(field))
			.andExpect(jsonPath("$.errors[0].code").value(code));
		verifyNoInteractions(votes);
	}

	@Test
	void rejectsAnonymousAndAdminAndHasNoQuestionVoteRoute() throws Exception {
		String body = "{\"state\":\"UPVOTE\"}";
		mvc.perform(put(ARTICLE_PATH).contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isUnauthorized());
		mvc.perform(put(ARTICLE_PATH).with(as(Role.ADMIN)).contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		mvc.perform(put("/api/v1/questions/" + TARGET + "/vote").with(as(Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
		verifyNoInteractions(votes);
	}

	private static JwtRequestPostProcessor as(Role role) {
		return jwt().jwt(token -> token.subject(MEMBER.toString()).jti(UUID.randomUUID().toString())
				.issuedAt(Instant.now()).claim(JwtTokenProvider.CLAIM_ROLE, role.name())
				.claim(JwtTokenProvider.CLAIM_STATUS, "ACTIVE")
				.claim(JwtTokenProvider.CLAIM_TOKEN_TYPE, JwtTokenProvider.TOKEN_TYPE_ACCESS))
			.authorities(new SimpleGrantedAuthority(role.authority()));
	}

}
