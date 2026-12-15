package com.mediq.verification;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import com.mediq.verification.entity.DoctorVerification;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DoctorVerificationRepository extends JpaRepository<DoctorVerification, UUID> {

	@Query("select v.accountId from DoctorVerification v where v.id = :id")
	Optional<UUID> findApplicantId(@Param("id") UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<DoctorVerification> findForUpdateById(UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<DoctorVerification> findByAccountIdAndTypeAndStatus(UUID accountId, VerificationType type,
			VerificationStatus status);

	boolean existsByAccountId(UUID accountId);

	boolean existsByAccountIdAndStatus(UUID accountId, VerificationStatus status);

	boolean existsByAccountIdAndStatusIn(UUID accountId, Collection<VerificationStatus> statuses);

	boolean existsByAccountIdAndTypeAndStatus(UUID accountId, VerificationType type, VerificationStatus status);

	/** The newest request of an account: {@code submitted_at DESC, id DESC} (API-DV-04). */
	Optional<DoctorVerification> findFirstByAccountIdOrderBySubmittedAtDescIdDesc(UUID accountId);

	/** The newest request of an account among the given statuses: {@code submitted_at DESC, id DESC}. */
	Optional<DoctorVerification> findFirstByAccountIdAndStatusInOrderBySubmittedAtDescIdDesc(UUID accountId,
			Collection<VerificationStatus> statuses);

	/** Counts doctor verification requests in a given status (API-ADM-16). */
	long countByStatus(VerificationStatus status);

}
