package com.mediq.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

	Optional<RefreshToken> findByTokenHash(String tokenHash);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt where t.id = :id and t.revokedAt is null")
	int markRevokedIfActive(UUID id, Instant revokedAt);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt where t.familyId = :familyId and t.revokedAt is null")
	int revokeAllActiveByFamilyId(UUID familyId, Instant revokedAt);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt where t.accountId = :accountId and t.revokedAt is null")
	int revokeAllActiveByAccountId(UUID accountId, Instant revokedAt);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update RefreshToken t set t.revokedAt = :revokedAt "
			+ "where t.accountId = :accountId and t.familyId <> :currentFamilyId and t.revokedAt is null")
	int revokeOtherFamiliesByAccountId(UUID accountId, UUID currentFamilyId, Instant revokedAt);

}
