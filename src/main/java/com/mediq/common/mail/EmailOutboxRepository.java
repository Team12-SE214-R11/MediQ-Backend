package com.mediq.common.mail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mediq.common.mail.entity.EmailOutbox;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

	/** Closes overdue {@code PENDING} rows whose link already expired and scrubs raw token payloads (DB-05 §4.6a). */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(value = """
			WITH expired AS (
			    SELECT id FROM email_outbox
			     WHERE status = 'PENDING' AND expires_at <= :now
			     ORDER BY expires_at, id
			     LIMIT :batchSize FOR UPDATE SKIP LOCKED
			)
			UPDATE email_outbox e
			   SET status = 'FAILED', last_error = 'EXPIRED', payload = '{}'::jsonb
			  FROM expired
			 WHERE e.id = expired.id
			""", nativeQuery = true)
	int expireOverduePending(@Param("now") Instant now, @Param("batchSize") int batchSize);

	/** Physically deletes completed ({@code SENT}/{@code FAILED}) outbox rows older than {@code cutoff} (DB-05 §4.6e). */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(value = """
			WITH old AS (
			    SELECT id FROM email_outbox
			     WHERE status IN ('SENT', 'FAILED') AND created_at < :cutoff
			     ORDER BY created_at, id
			     LIMIT :batchSize FOR UPDATE SKIP LOCKED
			)
			DELETE FROM email_outbox e USING old WHERE e.id = old.id
			""", nativeQuery = true)
	int purgeCompletedOlderThan(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

}
