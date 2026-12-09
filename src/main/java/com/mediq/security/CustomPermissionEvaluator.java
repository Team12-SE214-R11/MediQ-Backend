package com.mediq.security;

import java.io.Serializable;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mediq.common.api.AppException;
import com.mediq.common.api.CommonErrorCode;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.StringUtils;

/**
 * Evaluates resource ownership permissions in {@code @PreAuthorize("... and hasPermission(...)")} expressions.
 * Returns HTTP {@code 404 NOT_FOUND} when a resource is missing or soft-deleted and {@code 403 NOT_OWNER}
 * when the authenticated actor is not the author.
 */
public class CustomPermissionEvaluator implements PermissionEvaluator {

	private static final Set<String> SUPPORTED_PERMISSIONS = Set.of("READ", "WRITE", "DELETE");

	private final List<OwnershipChecker> ownershipCheckers;

	/**
	 * Creates a permission evaluator backed by registered module {@link OwnershipChecker} beans.
	 *
	 * @param ownershipCheckers ownership resolvers supplied by domain modules
	 */
	public CustomPermissionEvaluator(List<OwnershipChecker> ownershipCheckers) {
		this.ownershipCheckers = ownershipCheckers == null ? List.of() : List.copyOf(ownershipCheckers);
	}

	/**
	 * Denies object-based permission checks because MediQ evaluates ownership by typed resource ID.
	 *
	 * @param authentication current security context authentication
	 * @param targetDomainObject domain object instance
	 * @param permission requested permission action
	 * @return always {@code false}
	 */
	@Override
	public boolean hasPermission(Authentication authentication, Object targetDomainObject, Object permission) {
		return false;
	}

	/**
	 * Evaluates ownership for a typed resource ID by delegating lookup to a matching {@link OwnershipChecker}.
	 *
	 * @param authentication current security context authentication
	 * @param targetId target resource UUID (as {@link UUID} or UUID string)
	 * @param targetType target domain resource type name
	 * @param permission requested permission action ({@code READ}, {@code WRITE}, or {@code DELETE})
	 * @return {@code true} when the authenticated actor owns the active resource; {@code false} on invalid input
	 * @throws AppException with {@link CommonErrorCode#NOT_FOUND} when the resource is missing or soft-deleted,
	 *                      or {@link CommonErrorCode#NOT_OWNER} when owned by another account
	 * @throws IllegalStateException when no {@link OwnershipChecker} supports {@code targetType}
	 */
	@Override
	public boolean hasPermission(
		Authentication authentication,
		Serializable targetId,
		String targetType,
		Object permission
	) {
		if (!isAuthenticatedActor(authentication) || targetId == null || !StringUtils.hasText(targetType)
			|| !isSupportedPermission(permission)) {
			return false;
		}

		Optional<UUID> actorId = extractActorId(authentication);
		Optional<UUID> resourceId = parseUuid(targetId);
		if (actorId.isEmpty() || resourceId.isEmpty()) {
			return false;
		}

		OwnershipChecker checker = resolveChecker(targetType);
		UUID ownerId = checker.findOwnerId(resourceId.get())
			.orElseThrow(() -> new AppException(CommonErrorCode.NOT_FOUND));

		if (!ownerId.equals(actorId.get())) {
			throw new AppException(CommonErrorCode.NOT_OWNER);
		}
		return true;
	}

	private static boolean isAuthenticatedActor(Authentication authentication) {
		return authentication != null
			&& authentication.isAuthenticated()
			&& !(authentication instanceof AnonymousAuthenticationToken);
	}

	private static boolean isSupportedPermission(Object permission) {
		if (permission == null) {
			return false;
		}
		String normalized = permission.toString().trim().toUpperCase(Locale.ROOT);
		return SUPPORTED_PERMISSIONS.contains(normalized);
	}

	private static Optional<UUID> extractActorId(Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			String userIdClaim = jwtAuth.getToken().getClaimAsString(JwtTokenProvider.CLAIM_USER_ID);
			Optional<UUID> fromClaim = parseUuid(userIdClaim);
			if (fromClaim.isPresent()) {
				return fromClaim;
			}
		}
		return parseUuid(authentication.getName());
	}

	private static Optional<UUID> parseUuid(Object rawId) {
		if (rawId instanceof UUID uuid) {
			return Optional.of(uuid);
		}
		if (rawId instanceof String text && StringUtils.hasText(text)) {
			try {
				return Optional.of(UUID.fromString(text.trim()));
			}
			catch (IllegalArgumentException ignored) {
				return Optional.empty();
			}
		}
		return Optional.empty();
	}

	private OwnershipChecker resolveChecker(String targetType) {
		return ownershipCheckers.stream()
			.filter(checker -> checker.supports(targetType))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("No OwnershipChecker registered for targetType: " + targetType));
	}

}
