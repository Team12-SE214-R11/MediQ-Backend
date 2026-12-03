package com.mediq.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, UUID> {

	boolean existsByEmailAndDeletedAtIsNull(String email);

	boolean existsByUsernameAndDeletedAtIsNull(String username);

	Optional<Account> findByEmailAndDeletedAtIsNull(String email);

	Optional<Account> findByIdAndDeletedAtIsNull(UUID id);

}
