package com.mediq.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.entity.PasswordResetToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {

	/** Finds a password reset token row by its SHA-256 hex digest. */
	Optional<PasswordResetToken> findByTokenHash(String tokenHash);

	/** Deletes prior unused reset tokens before issuing a replacement (required by partial unique index). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from PasswordResetToken t where t.accountId = :accountId and t.usedAt is null")
	int deleteUnusedByAccountId(UUID accountId);

	/** Atomically consumes a password reset token once. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update PasswordResetToken t set t.usedAt = :usedAt where t.id = :id and t.usedAt is null")
	int markUsedIfUnused(UUID id, Instant usedAt);

}
