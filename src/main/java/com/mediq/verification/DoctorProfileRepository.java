package com.mediq.verification;

import java.util.Optional;
import java.util.UUID;

import com.mediq.verification.entity.DoctorProfile;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DoctorProfileRepository extends JpaRepository<DoctorProfile, UUID> {

	/** Refresh the five verified fields atomically, preserving the owner's visibility choice. */
	@Modifying
	@Query(value = """
			insert into doctor_profiles (account_id, license_number, specialty, professional_title, workplace, practice_start_year)
			select account_id, license_number, specialty, professional_title, workplace, practice_start_year
			from doctor_verifications where id = :requestId
			on conflict (account_id) do update set license_number = excluded.license_number,
			    specialty = excluded.specialty, professional_title = excluded.professional_title,
			    workplace = excluded.workplace, practice_start_year = excluded.practice_start_year
			""", nativeQuery = true)
	void publishVerifiedDetails(@Param("requestId") UUID requestId);

	/** Locks the row, so two quick toggles apply one after the other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from DoctorProfile p where p.accountId = :accountId")
	Optional<DoctorProfile> lockByAccountId(@Param("accountId") UUID accountId);

	Optional<DoctorProfile> findByAccountId(UUID accountId);

}
