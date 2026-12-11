package com.mediq.verification;

import java.util.Optional;
import java.util.UUID;

import com.mediq.verification.entity.DoctorProfile;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DoctorProfileRepository extends JpaRepository<DoctorProfile, UUID> {

	/** Locks the row, so two quick toggles apply one after the other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from DoctorProfile p where p.accountId = :accountId")
	Optional<DoctorProfile> lockByAccountId(@Param("accountId") UUID accountId);

	Optional<DoctorProfile> findByAccountId(UUID accountId);

}
