package com.mediq.verification.internal;

import com.mediq.verification.DoctorVerificationRepository;
import com.mediq.verification.VerificationStatsService;
import com.mediq.verification.entity.DoctorVerification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default implementation of {@link VerificationStatsService} backed by {@link DoctorVerificationRepository}.
 */
@Service
public class VerificationStatsServiceImpl implements VerificationStatsService {

	private final DoctorVerificationRepository doctorVerificationRepository;

	/** Creates the service backed by {@link DoctorVerificationRepository}. */
	public VerificationStatsServiceImpl(DoctorVerificationRepository doctorVerificationRepository) {
		this.doctorVerificationRepository = doctorVerificationRepository;
	}

	/** Counts {@code PENDING} verification requests without mutating data (API-ADM-16). */
	@Override
	@Transactional(readOnly = true)
	public long countPendingVerifications() {
		return doctorVerificationRepository.countByStatus(DoctorVerification.Status.PENDING);
	}

}
