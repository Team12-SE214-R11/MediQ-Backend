package com.mediq.common.mail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EmailOutboxRepository extends JpaRepository<EmailOutbox, UUID> {

	@Query("""
			select e from EmailOutbox e
			where e.status = com.mediq.common.mail.EmailOutboxStatus.PENDING
			  and e.nextAttemptAt <= :now
			order by e.nextAttemptAt asc, e.id asc
			""")
	List<EmailOutbox> findDuePending(Instant now, Pageable pageable);

}
