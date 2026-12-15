package com.mediq.user;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import com.mediq.security.Role;
import com.mediq.user.entity.Account;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

	/** Returns an offset page of all non-deleted accounts (including {@code ADMIN}) for admin management. */
	Page<Account> findByDeletedAtIsNull(Pageable pageable);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<Account> findForUpdateByIdAndDeletedAtIsNull(UUID id);

	/** Loads a non-deleted account matching {@code role} (used for the singleton {@code ADMIN}). */
	Optional<Account> findFirstByRoleAndDeletedAtIsNull(Role role);

	/** Counts non-deleted accounts matching both {@code role} and {@code status} (API-ADM-16). */
	long countByRoleAndStatusAndDeletedAtIsNull(Role role, AccountStatus status);

	/** Projects {@code id} and {@code username} for non-deleted accounts matching {@code ids}. */
	@Query("select a.id as id, a.username as username from Account a where a.id in :ids and a.deletedAt is null")
	List<ActorUsernameProjection> findActiveUsernamesByIds(Collection<UUID> ids);

	/** Lightweight projection of non-deleted account usernames for audit log rendering. */
	interface ActorUsernameProjection {

		UUID getId();

		String getUsername();

	}

	/** Claims up to {@code batchSize} expired suspended accounts using {@code FOR UPDATE SKIP LOCKED}. */
	@Query(value = """
			SELECT id AS id, token_valid_after AS tokenValidAfter
			  FROM accounts
			 WHERE status = 'SUSPENDED' AND suspended_until <= :now
			 ORDER BY suspended_until, id
			 LIMIT :batchSize
			   FOR UPDATE SKIP LOCKED
			""", nativeQuery = true)
	List<ExpiredSuspensionProjection> findExpiredSuspensions(@Param("now") Instant now,
			@Param("batchSize") int batchSize);

	/** Reactivates expired suspended accounts without clearing {@code token_valid_after} (NFR-04.6). */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("""
			update Account a
			set a.status = com.mediq.user.AccountStatus.ACTIVE,
			    a.suspendedUntil = null,
			    a.suspensionReason = null
			where a.id in :ids
			  and a.status = com.mediq.user.AccountStatus.SUSPENDED
			  and a.suspendedUntil <= :now
			""")
	int unsuspendByIds(@Param("ids") Collection<UUID> ids, @Param("now") Instant now);

	/** Projection of expired suspended accounts for auto-unsuspend and Redis cache refresh. */
	interface ExpiredSuspensionProjection {

		UUID getId();

		Instant getTokenValidAfter();

	}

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
