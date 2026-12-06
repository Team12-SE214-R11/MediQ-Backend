package com.mediq.common.mail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.mail.entity.EmailOutbox;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface EmailOutboxRepository extends JpaRepository<EmailOutbox, UUID> {

	@Query("""
			select e from EmailOutbox e
			where e.status = com.mediq.common.mail.EmailOutboxStatus.PENDING
			  and e.nextAttemptAt <= :now
			order by e.nextAttemptAt asc, e.id asc
			""")
	List<EmailOutbox> findDuePending(Instant now, Pageable pageable);

	/** Atomically pushes {@code nextAttemptAt} forward so concurrent dispatchers cannot claim the same row. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("""
			update EmailOutbox e
			set e.nextAttemptAt = :leaseUntil
			where e.id = :id
			  and e.status = com.mediq.common.mail.EmailOutboxStatus.PENDING
			  and e.nextAttemptAt <= :now
			""")
	int claimPendingDispatch(UUID id, Instant now, Instant leaseUntil);

}
