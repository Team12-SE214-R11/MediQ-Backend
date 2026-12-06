package com.mediq.auth;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.auth.entity.Passkey;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface PasskeyRepository extends JpaRepository<Passkey, UUID> {

	/** Counts registered Passkeys for an account to enforce the 10-key cap (NFR-06.13). */
	long countByAccountId(UUID accountId);

	/** Lists all Passkeys belonging to {@code accountId} ordered by creation time. */
	List<Passkey> findAllByAccountIdOrderByCreatedAtAsc(UUID accountId);

	/** Loads a Passkey only when it belongs to {@code accountId} (UC-AUTH-010 ownership check). */
	Optional<Passkey> findByIdAndAccountId(UUID id, UUID accountId);

	/** Looks up a Passkey by Base64URL WebAuthn {@code credentialId} during assertion verification. */
	Optional<Passkey> findByCredentialId(String credentialId);

	/** Checks whether a WebAuthn {@code credentialId} has already been registered globally. */
	boolean existsByCredentialId(String credentialId);

	/** Removes every Passkey of an account when it is deleted (BR-25c). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from Passkey p where p.accountId = :accountId")
	int deleteAllByAccountId(UUID accountId);

}
