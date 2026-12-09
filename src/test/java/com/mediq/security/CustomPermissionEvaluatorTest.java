package com.mediq.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class CustomPermissionEvaluatorTest {

	private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

	private static final UUID OTHER_USER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

	private static final UUID ADMIN_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

	private static final UUID EXISTING_QUESTION_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

	private static final UUID MISSING_QUESTION_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

	private final CustomPermissionEvaluator evaluator = new CustomPermissionEvaluator(List.of(new StubQuestionChecker()));

	@Test
	void hasPermissionAllowsOwnerWithJwtUserIdClaim() {
		Authentication auth = jwtAuth(OWNER_ID, "ROLE_NORMAL_USER");

		boolean allowed = evaluator.hasPermission(auth, EXISTING_QUESTION_ID, "Question", "WRITE");

		assertThat(allowed).isTrue();
	}

	@Test
	void hasPermissionAllowsOwnerWithStringUuidAndLowercasePermission() {
		Authentication auth = new UsernamePasswordAuthenticationToken(
			OWNER_ID.toString(), "n/a", List.of(new SimpleGrantedAuthority("ROLE_VERIFIED_DOCTOR")));

		boolean allowed = evaluator.hasPermission(auth, EXISTING_QUESTION_ID.toString(), "Question", "delete");

		assertThat(allowed).isTrue();
	}

	@Test
	void hasPermissionThrowsNotOwnerForDifferentActor() {
		Authentication auth = jwtAuth(OTHER_USER_ID, "ROLE_NORMAL_USER");

		assertThatThrownBy(() -> evaluator.hasPermission(auth, EXISTING_QUESTION_ID, "Question", "WRITE"))
			.isInstanceOf(AppException.class)
			.extracting(ex -> ((AppException) ex).getErrorCode())
			.isEqualTo(CommonErrorCode.NOT_OWNER);
	}

	@Test
	void hasPermissionDoesNotBypassOwnershipForAdmin() {
		Authentication adminAuth = jwtAuth(ADMIN_ID, "ROLE_ADMIN");

		assertThatThrownBy(() -> evaluator.hasPermission(adminAuth, EXISTING_QUESTION_ID, "Question", "DELETE"))
			.isInstanceOf(AppException.class)
			.extracting(ex -> ((AppException) ex).getErrorCode())
			.isEqualTo(CommonErrorCode.NOT_OWNER);
	}

	@Test
	void hasPermissionThrowsNotFoundWhenResourceMissingOrSoftDeleted() {
		Authentication auth = jwtAuth(OWNER_ID, "ROLE_NORMAL_USER");

		assertThatThrownBy(() -> evaluator.hasPermission(auth, MISSING_QUESTION_ID, "Question", "WRITE"))
			.isInstanceOf(AppException.class)
			.extracting(ex -> ((AppException) ex).getErrorCode())
			.isEqualTo(CommonErrorCode.NOT_FOUND);
	}

	@Test
	void hasPermissionReturnsFalseForAnonymousOrInvalidInputs() {
		Authentication anonymous = new AnonymousAuthenticationToken(
			"key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));
		Authentication validAuth = jwtAuth(OWNER_ID, "ROLE_NORMAL_USER");

		assertThat(evaluator.hasPermission(null, EXISTING_QUESTION_ID, "Question", "WRITE")).isFalse();
		assertThat(evaluator.hasPermission(anonymous, EXISTING_QUESTION_ID, "Question", "WRITE")).isFalse();
		assertThat(evaluator.hasPermission(validAuth, "not-a-uuid", "Question", "WRITE")).isFalse();
		assertThat(evaluator.hasPermission(validAuth, EXISTING_QUESTION_ID, "Question", "ADMIN_BYPASS")).isFalse();
		assertThat(evaluator.hasPermission(validAuth, new Object(), "WRITE")).isFalse();
	}

	@Test
	void hasPermissionThrowsIllegalStateWhenTargetTypeHasNoChecker() {
		Authentication auth = jwtAuth(OWNER_ID, "ROLE_NORMAL_USER");

		assertThatThrownBy(() -> evaluator.hasPermission(auth, EXISTING_QUESTION_ID, "UnknownResource", "WRITE"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("UnknownResource");
	}

	private static Authentication jwtAuth(UUID userId, String authority) {
		Jwt jwt = new Jwt(
			"token",
			Instant.now(),
			Instant.now().plusSeconds(300),
			Map.of("alg", "HS256"),
			Map.of(JwtTokenProvider.CLAIM_USER_ID, userId.toString(), "sub", userId.toString())
		);
		return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(authority)));
	}

	private static final class StubQuestionChecker implements OwnershipChecker {

		@Override
		public boolean supports(String targetType) {
			return "Question".equals(targetType);
		}

		@Override
		public Optional<UUID> findOwnerId(UUID resourceId) {
			return EXISTING_QUESTION_ID.equals(resourceId) ? Optional.of(OWNER_ID) : Optional.empty();
		}

	}

}
