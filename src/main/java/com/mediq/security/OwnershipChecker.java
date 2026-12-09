package com.mediq.security;

import java.util.Optional;
import java.util.UUID;

/**
 * Service provider interface implemented by domain modules to resolve resource ownership
 * for method-level {@code hasPermission} checks.
 */
public interface OwnershipChecker {

	/**
	 * Returns whether this checker handles the given SpEL target resource type.
	 *
	 * @param targetType domain resource type name (for example {@code "Question"} or {@code "Comment"})
	 * @return {@code true} if this checker resolves ownership for {@code targetType}
	 */
	boolean supports(String targetType);

	/**
	 * Finds the owner account ID of an active (non-soft-deleted) resource.
	 *
	 * @param resourceId target resource UUID
	 * @return owner account UUID, or empty if the resource does not exist or is soft-deleted
	 */
	Optional<UUID> findOwnerId(UUID resourceId);

}
