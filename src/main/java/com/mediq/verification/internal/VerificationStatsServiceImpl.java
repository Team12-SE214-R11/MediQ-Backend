package com.mediq.verification.internal;

import com.mediq.verification.VerificationStatsService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link VerificationStatsService} querying {@code doctor_verifications}.
 */
@Service
public class VerificationStatsServiceImpl implements VerificationStatsService {

	private final JdbcTemplate jdbcTemplate;

	/** Creates the service backed by {@link JdbcTemplate}. */
	public VerificationStatsServiceImpl(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/** Counts {@code PENDING} verification requests without mutating data (API-ADM-16). */
	@Override
	@Transactional(readOnly = true)
	public long countPendingVerifications() {
		Long count = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM doctor_verifications WHERE status = 'PENDING'", Long.class);
		return count == null ? 0L : count;
	}

}
