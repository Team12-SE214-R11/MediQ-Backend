package com.mediq.user;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import com.mediq.security.Role;
import com.mediq.user.entity.Account;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

	/** Checks whether a non-deleted account uses the normalized email. */
	boolean existsByEmailAndDeletedAtIsNull(String email);

	/** Checks whether a non-deleted account uses the normalized username. */
	boolean existsByUsernameAndDeletedAtIsNull(String username);

	/** Loads a non-deleted account by normalized email. */
	Optional<Account> findByEmailAndDeletedAtIsNull(String email);

	/** Loads a non-deleted account by UUID. */
	Optional<Account> findByIdAndDeletedAtIsNull(UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<Account> findForUpdateByIdAndDeletedAtIsNull(UUID id);

	/** Loads a non-deleted account matching {@code role} (used for the singleton {@code ADMIN}). */
	Optional<Account> findFirstByRoleAndDeletedAtIsNull(Role role);

	/** Reads only author display data, including the anonymized rows left after account deletion. */
	@Query("""
			select a.id as id, a.username as username, a.displayName as displayName, a.avatarKey as avatarKey,
			       a.status as status, a.role as role
			from Account a where a.id in :ids
			""")
	List<AuthorView> findAuthorViews(@Param("ids") Collection<UUID> ids);

	interface AuthorView {
		UUID getId();
		String getUsername();
		String getDisplayName();
		String getAvatarKey();
		AccountStatus getStatus();
		Role getRole();
	}

}
