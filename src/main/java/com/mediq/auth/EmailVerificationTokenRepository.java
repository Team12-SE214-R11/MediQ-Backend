package com.mediq.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, UUID> {

	Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from EmailVerificationToken t where t.accountId = :accountId and t.usedAt is null")
	int deleteUnusedByAccountId(UUID accountId);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update EmailVerificationToken t set t.usedAt = :usedAt where t.id = :id and t.usedAt is null")
	int markUsedIfUnused(UUID id, Instant usedAt);

}
