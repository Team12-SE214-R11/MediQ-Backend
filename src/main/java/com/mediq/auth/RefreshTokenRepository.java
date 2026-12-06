package com.mediq.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.entity.RefreshToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

	/** Finds a session Refresh Token record by its SHA-256 hex digest. */
	Optional<RefreshToken> findByTokenHash(String tokenHash);

	/** Atomically revokes one active Refresh Token (used during rotation and logout). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt where t.id = :id and t.revokedAt is null")
	int markRevokedIfActive(UUID id, Instant revokedAt);

	/** Revokes all remaining active tokens in a session family after reuse detection. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt where t.familyId = :familyId and t.revokedAt is null")
	int revokeAllActiveByFamilyId(UUID familyId, Instant revokedAt);

	/** Revokes all active Refresh Tokens belonging to an account (used on password reset). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt where t.accountId = :accountId and t.revokedAt is null")
	int revokeAllActiveByAccountId(UUID accountId, Instant revokedAt);

	/** Revokes all active session families of an account except {@code currentFamilyId} (change password). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt "
			+ "where t.accountId = :accountId and t.familyId <> :currentFamilyId and t.revokedAt is null")
	int revokeOtherFamiliesByAccountId(UUID accountId, UUID currentFamilyId, Instant revokedAt);

}
