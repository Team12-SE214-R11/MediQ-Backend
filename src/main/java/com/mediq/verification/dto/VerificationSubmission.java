package com.mediq.verification.dto;

import java.util.List;

/**
 * The multipart form of API-DV-01..03, before validation: any field may be null or blank here, and the service reports
 * all problems together as a 422.
 */
public record VerificationSubmission(String licenseNumber, String specialty, String professionalTitle,
		String workplace, Integer practiceStartYear, Boolean consentAccepted, List<UploadedFile> certificateFiles) {
}
