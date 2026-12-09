package com.mediq.verification;

import java.util.UUID;

import com.mediq.verification.entity.VerificationHistoryEntry;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VerificationHistoryRepository extends JpaRepository<VerificationHistoryEntry, UUID> {

	/** Every event of every request of one account; pass a pageable sorted by {@code occurredAt, id} descending. */
	@Query("""
			select e from VerificationHistoryEntry e
			where e.verificationId in (select v.id from DoctorVerification v where v.accountId = :accountId)
			""")
	Page<VerificationHistoryEntry> findByAccountId(@Param("accountId") UUID accountId, Pageable pageable);

}
