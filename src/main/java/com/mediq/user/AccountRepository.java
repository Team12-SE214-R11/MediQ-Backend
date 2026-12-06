package com.mediq.user;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.Role;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<Account, UUID> {

	/** Checks whether a non-deleted account uses the normalized email. */
	boolean existsByEmailAndDeletedAtIsNull(String email);

	/** Checks whether a non-deleted account uses the normalized username. */
	boolean existsByUsernameAndDeletedAtIsNull(String username);

	/** Loads a non-deleted account by normalized email. */
	Optional<Account> findByEmailAndDeletedAtIsNull(String email);

	/** Loads a non-deleted account by UUID. */
	Optional<Account> findByIdAndDeletedAtIsNull(UUID id);

	/** Loads a non-deleted account matching {@code role} (used for the singleton {@code ADMIN}). */
	Optional<Account> findFirstByRoleAndDeletedAtIsNull(Role role);

	/** Projects {@code id} and {@code username} for non-deleted accounts matching {@code ids}. */
	@Query("select a.id as id, a.username as username from Account a where a.id in :ids and a.deletedAt is null")
	List<ActorUsernameProjection> findActiveUsernamesByIds(Collection<UUID> ids);

	/** Lightweight projection of non-deleted account usernames for audit log rendering. */
	interface ActorUsernameProjection {

		UUID getId();

		String getUsername();

	}

}
