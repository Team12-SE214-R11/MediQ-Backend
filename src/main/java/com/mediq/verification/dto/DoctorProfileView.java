package com.mediq.verification.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mediq.common.api.AuthorSummary;

/**
 * Public Doctor Profile of {@code GET /doctors/{userId}} (API-DV-11): only what an Admin approved, never the full
 * license number, the e-mail, a review reason or the certificate files.
 *
 * @param user the doctor as an author; {@code verifiedDoctor} is the badge, derived on read (BR-05)
 * @param experienceYears the current UTC year minus {@code practiceStartYear}, never below 0
 * @param licenseNumberMasked at most the last four characters
 * @param activeArticleCount articles that are not deleted, counted on read
 * @param verificationStatus {@code APPROVED}, or {@code REVOKED} after a revocation; a pending UPDATE never replaces it
 * @param revokedLabel "Không còn được xác minh" when revoked, else null
 * @param pendingUpdate whether an UPDATE request waits for a decision; only the owner receives it, for anybody else
 *        the field is left out
 */
public record DoctorProfileView(UUID profileId, AuthorSummary user, String professionalTitle, String specialty,
		String workplace, int practiceStartYear, int experienceYears, String licenseNumberMasked, String bio,
		int activeArticleCount, String verificationStatus, boolean hidden, String revokedLabel,
		@JsonInclude(JsonInclude.Include.NON_NULL) Boolean pendingUpdate) {
}
