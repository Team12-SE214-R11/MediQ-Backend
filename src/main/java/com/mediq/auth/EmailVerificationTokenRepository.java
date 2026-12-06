package com.mediq.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.entity.EmailVerificationToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, UUID> {

	/** Finds a verification token row by its SHA-256 hex digest. */
	Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

	/** Removes prior unused verification tokens so partial unique index constraints allow re-issuance. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from EmailVerificationToken t where t.accountId = :accountId and t.usedAt is null")
	int deleteUnusedByAccountId(UUID accountId);

	/** Atomically marks a verification token as consumed if not already used. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update EmailVerificationToken t set t.usedAt = :usedAt where t.id = :id and t.usedAt is null")
	int markUsedIfUnused(UUID id, Instant usedAt);

}
