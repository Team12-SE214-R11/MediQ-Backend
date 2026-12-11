package com.mediq.verification;

import java.util.List;
import java.util.UUID;

import com.mediq.verification.entity.LicenseFile;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LicenseFileRepository extends JpaRepository<LicenseFile, UUID> {

	List<LicenseFile> findByVerificationIdOrderByUploadedAtAscIdAsc(UUID verificationId);

}
