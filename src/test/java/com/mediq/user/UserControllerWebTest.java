package com.mediq.user;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import com.mediq.common.api.ImageInfo;
import com.mediq.security.AccountRevocationLookup;
import com.mediq.security.JwtTokenProvider;
import com.mediq.security.RefreshCookieFactory;
import com.mediq.security.Role;
import com.mediq.security.SecurityConfig;
import com.mediq.security.TokenRevocationStore;
import com.mediq.user.dto.PublicProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = UserController.class)
@Import({ SecurityConfig.class, RefreshCookieFactory.class })
class UserControllerWebTest {

	private static final UUID ME = UUID.fromString("c33f1067-8c72-42b3-b8ec-46238902f331");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private UserProfileService userProfileService;

	@MockitoBean
	private AccountDeletionService accountDeletionService;

	@MockitoBean
	private TokenRevocationStore tokenRevocationStore;

	@MockitoBean
	private AccountRevocationLookup accountRevocationLookup;

	@BeforeEach
	void stubActiveAccountLookup() {
		when(accountRevocationLookup.findAuthState(any()))
			.thenReturn(Optional.of(new AccountRevocationLookup.AccountAuthState(true, null)));
	}

	private static PublicProfile profile(String displayName, String bio) {
		return new PublicProfile(ME, "nguyen_duy", displayName, null, bio, false, AccountStatus.ACTIVE, null);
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
	void getOwnProfileReturnsTheDtoWithNullsKept() throws Exception {
		when(userProfileService.getOwnProfile(ME)).thenReturn(profile("Nguyễn Duy", null));

		mvc.perform(get("/api/v1/users/me").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(ME.toString()))
			.andExpect(jsonPath("$.username").value("nguyen_duy"))
			.andExpect(jsonPath("$.displayName").value("Nguyễn Duy"))
			.andExpect(jsonPath("$.avatarUrl").value((Object) null))
			.andExpect(jsonPath("$.bio").value((Object) null))
			.andExpect(jsonPath("$.verifiedDoctor").value(false))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.doctorProfileUrl").value((Object) null))
			.andExpect(jsonPath("$.email").doesNotExist());
	}

	@Test
	void profileEndpointsNeedATokenAndRejectAdmin() throws Exception {
		mvc.perform(get("/api/v1/users/me")).andExpect(status().isUnauthorized());

		mvc.perform(get("/api/v1/users/me").with(as(UUID.randomUUID(), Role.ADMIN)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
		mvc.perform(get("/api/v1/users/" + ME).with(as(UUID.randomUUID(), Role.ADMIN)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(userProfileService);
	}

	@Test
	void patchTrimsInputAndKeepsBioWhenItIsAbsent() throws Exception {
		when(userProfileService.updateOwnProfile(ME, "Nguyễn Duy", null)).thenReturn(profile("Nguyễn Duy", null));

		mvc.perform(patch("/api/v1/users/me").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"displayName\": \"  Nguyễn Duy  \"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.displayName").value("Nguyễn Duy"));

		verify(userProfileService).updateOwnProfile(ME, "Nguyễn Duy", null);
	}

	@Test
	void patchWithEmptyBioPassesTheEmptyStringToClearIt() throws Exception {
		when(userProfileService.updateOwnProfile(ME, "Nguyễn Duy", "")).thenReturn(profile("Nguyễn Duy", ""));

		mvc.perform(patch("/api/v1/users/me").with(as(ME, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"displayName\": \"Nguyễn Duy\", \"bio\": \"   \"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.bio").value(""));
	}

	@Test
	void patchRejectsAnExplicitNullBio() throws Exception {
		mvc.perform(patch("/api/v1/users/me").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"displayName\": \"Nguyễn Duy\", \"bio\": null}"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value("bio"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));

		verifyNoInteractions(userProfileService);
	}

	@Test
	void patchValidatesDisplayNameAndBio() throws Exception {
		assertPatchError("{}", "displayName", "REQUIRED");
		assertPatchError("{\"displayName\": \"   \"}", "displayName", "BLANK");
		assertPatchError("{\"displayName\": \"ab\"}", "displayName", "MIN_LENGTH_NOT_REACHED");
		assertPatchError("{\"displayName\": \"" + "a".repeat(101) + "\"}", "displayName", "MAX_LENGTH_EXCEEDED");
		assertPatchError("{\"displayName\": \"Duy <script>\"}", "displayName", "INVALID_FORMAT");
		assertPatchError("{\"displayName\": \"Nguyễn Duy\", \"bio\": \"" + "b".repeat(501) + "\"}", "bio",
				"MAX_LENGTH_EXCEEDED");

		verifyNoInteractions(userProfileService);
	}

	@Test
	void patchCannotChangeEmailUsernameRoleOrAvatar() throws Exception {
		for (String extra : new String[] { "email", "username", "role", "status", "avatarUrl" }) {
			mvc.perform(patch("/api/v1/users/me").with(as(ME, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"displayName\": \"Nguyễn Duy\", \"" + extra + "\": \"x\"}"))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.errors[0].field").value(extra));
		}

		verifyNoInteractions(userProfileService);
	}

	private void assertPatchError(String body, String field, String code) throws Exception {
		mvc.perform(patch("/api/v1/users/me").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value(field))
			.andExpect(jsonPath("$.errors[0].code").value(code));
	}

	@Test
	void publicProfileOfAnotherMember() throws Exception {
		UUID other = UUID.randomUUID();
		when(userProfileService.getPublicProfile(other)).thenReturn(new PublicProfile(other, "bacsi_an", "Bác sĩ An",
				"https://media.test/avatars/x/thumbnail.jpg", "Bác sĩ nội khoa.", true, AccountStatus.ACTIVE,
				"/doctors/" + other));

		mvc.perform(get("/api/v1/users/" + other).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.username").value("bacsi_an"))
			.andExpect(jsonPath("$.verifiedDoctor").value(true))
			.andExpect(jsonPath("$.doctorProfileUrl").value("/doctors/" + other));
	}

	@Test
	void publicProfileNotFoundAndMalformedId() throws Exception {
		UUID missing = UUID.randomUUID();
		when(userProfileService.getPublicProfile(missing)).thenThrow(AppException.notFound());

		mvc.perform(get("/api/v1/users/" + missing).with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));

		mvc.perform(get("/api/v1/users/not-a-uuid").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("userId"))
			.andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
	}

	@Test
	void avatarUploadReturnsTheThreeUrls() throws Exception {
		UUID imageId = UUID.randomUUID();
		byte[] bytes = { 1, 2, 3 };
		when(userProfileService.updateAvatar(eq(ME), eq(bytes))).thenReturn(new ImageInfo(imageId,
				"https://media.test/o.png", "https://media.test/d.jpg", "https://media.test/t.jpg"));

		mvc.perform(multipart(HttpMethod.PUT, "/api/v1/users/me/avatar")
			.file(new MockMultipartFile("file", "me.png", MediaType.IMAGE_PNG_VALUE, bytes))
			.with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.imageId").value(imageId.toString()))
			.andExpect(jsonPath("$.originalUrl").value("https://media.test/o.png"))
			.andExpect(jsonPath("$.displayUrl").value("https://media.test/d.jpg"))
			.andExpect(jsonPath("$.thumbnailUrl").value("https://media.test/t.jpg"));
	}

	@Test
	void avatarUploadWithoutFileIsRequired() throws Exception {
		mvc.perform(multipart(HttpMethod.PUT, "/api/v1/users/me/avatar").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("file"))
			.andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
	}

	@Test
	void avatarUploadRejectsAdmin() throws Exception {
		mvc.perform(multipart(HttpMethod.PUT, "/api/v1/users/me/avatar")
			.file(new MockMultipartFile("file", "a.png", MediaType.IMAGE_PNG_VALUE, new byte[] { 1 }))
			.with(as(UUID.randomUUID(), Role.ADMIN)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(userProfileService);
	}

	@Test
	void deleteAvatarIsIdempotentAndReturnsNoContent() throws Exception {
		mvc.perform(delete("/api/v1/users/me/avatar").with(as(ME, Role.NORMAL_USER)))
			.andExpect(status().isNoContent())
			.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));

		verify(userProfileService).deleteAvatar(ME);
	}

	@Test
	void deleteAvatarRejectsAdminAndAnonymous() throws Exception {
		mvc.perform(delete("/api/v1/users/me/avatar")).andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/v1/users/me/avatar").with(as(UUID.randomUUID(), Role.ADMIN)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(userProfileService);
	}

	@Test
	void deleteAccountReturns204AndClearsTheRefreshCookie() throws Exception {
		mvc.perform(delete("/api/v1/users/me").with(as(ME, Role.VERIFIED_DOCTOR))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"password\": \"MediQ!Example2026\"}"))
			.andExpect(status().isNoContent())
			.andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.allOf(
					org.hamcrest.Matchers.startsWith("refreshToken=;"),
					org.hamcrest.Matchers.containsString("Path=/api/v1/auth"),
					org.hamcrest.Matchers.containsString("Max-Age=0"),
					org.hamcrest.Matchers.containsString("HttpOnly"))));

		verify(accountDeletionService).deleteOwnAccount(ME, "MediQ!Example2026");
	}

	@Test
	void deleteAccountWithWrongPasswordIs403InvalidPassword() throws Exception {
		doThrow(new AppException(UserErrorCode.INVALID_PASSWORD)).when(accountDeletionService)
			.deleteOwnAccount(eq(ME), any());

		mvc.perform(delete("/api/v1/users/me").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"password\": \"wrong\"}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("INVALID_PASSWORD"))
			.andExpect(header().doesNotExist("Set-Cookie"));
	}

	@Test
	void deleteAccountTooManyWrongPasswordsIs429WithRetryAfter() throws Exception {
		doThrow(AppException.withDetails(CommonErrorCode.TOO_MANY_REQUESTS, java.util.Map.of("retryAfterSeconds", 540L)))
			.when(accountDeletionService)
			.deleteOwnAccount(eq(ME), any());

		mvc.perform(delete("/api/v1/users/me").with(as(ME, Role.NORMAL_USER))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"password\": \"anything\"}"))
			.andExpect(status().isTooManyRequests())
			.andExpect(header().string("Retry-After", "540"))
			.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
			.andExpect(jsonPath("$.details.retryAfterSeconds").value(540))
			.andExpect(header().doesNotExist("Set-Cookie"));
	}

	@Test
	void deleteAccountValidatesThePasswordField() throws Exception {
		for (String[] body : new String[][] { { "{}", "REQUIRED" }, { "{\"password\": \"\"}", "BLANK" },
				{ "{\"password\": \"   \"}", "BLANK" } }) {
			mvc.perform(delete("/api/v1/users/me").with(as(ME, Role.NORMAL_USER))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body[0]))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.errors[0].field").value("password"))
				.andExpect(jsonPath("$.errors[0].code").value(body[1]));
		}

		verifyNoInteractions(accountDeletionService);
	}

	@Test
	void deleteAccountRejectsAdmin() throws Exception {
		mvc.perform(delete("/api/v1/users/me").with(as(UUID.randomUUID(), Role.ADMIN))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"password\": \"x\"}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));

		verifyNoInteractions(accountDeletionService);
	}

}
