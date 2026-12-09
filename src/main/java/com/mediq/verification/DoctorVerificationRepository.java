package com.mediq.verification;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import com.mediq.verification.entity.DoctorVerification;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DoctorVerificationRepository extends JpaRepository<DoctorVerification, UUID> {

	boolean existsByAccountId(UUID accountId);

	boolean existsByAccountIdAndStatus(UUID accountId, VerificationStatus status);

	boolean existsByAccountIdAndStatusIn(UUID accountId, Collection<VerificationStatus> statuses);

	/** The newest request of an account: {@code submitted_at DESC, id DESC} (API-DV-04). */
	Optional<DoctorVerification> findFirstByAccountIdOrderBySubmittedAtDescIdDesc(UUID accountId);

}
