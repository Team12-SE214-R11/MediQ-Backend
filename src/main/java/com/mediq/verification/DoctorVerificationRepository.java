package com.mediq.verification;

import java.util.UUID;

import com.mediq.verification.entity.DoctorVerification;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data repository for {@link DoctorVerification} records.
 */
public interface DoctorVerificationRepository extends JpaRepository<DoctorVerification, UUID> {

	/** Counts verification requests in the given review status (API-ADM-16). */
	long countByStatus(DoctorVerification.Status status);

}
