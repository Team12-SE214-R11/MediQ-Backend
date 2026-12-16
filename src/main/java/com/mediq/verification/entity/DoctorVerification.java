package com.mediq.verification.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.mediq.verification.VerificationStatus;
import com.mediq.verification.VerificationType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

/**
 * One doctor verification request ({@code doctor_verifications}). A submission is write-once: the professional fields
 * and the evidence are never edited, a new request is made instead (BR-31). Only the status and the
 * decision columns change, through the methods below; the services check the state first.
 */
@Entity
@Table(name = "doctor_verifications")
public class DoctorVerification {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "account_id", nullable = false, updatable = false)
	private UUID accountId;

	@Enumerated(EnumType.STRING)
	@Column(name = "type", nullable = false, updatable = false, length = 20)
	private VerificationType type;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private VerificationStatus status = VerificationStatus.PENDING;

	@Column(name = "license_number", length = 50)
	private String licenseNumber;

	@Column(name = "specialty", length = 100)
	private String specialty;

	@Column(name = "professional_title", length = 100)
	private String professionalTitle;

	@Column(name = "workplace", length = 200)
	private String workplace;

	@Column(name = "practice_start_year")
	private Short practiceStartYear;

	@Column(name = "consented_at", nullable = false, updatable = false)
	private Instant consentedAt;

	@Column(name = "consent_version", nullable = false, updatable = false, length = 20)
	private String consentVersion;

	@Column(name = "rejection_reason", length = 1000)
	private String rejectionReason;

	@Column(name = "revocation_reason", length = 1000)
	private String revocationReason;

	@Generated
	@Column(name = "submitted_at", nullable = false, insertable = false, updatable = false)
	private Instant submittedAt;

	@Column(name = "decided_at")
	private Instant decidedAt;

	@Column(name = "license_files_purge_at")
	private Instant licenseFilesPurgeAt;

	@Column(name = "license_files_purge_started_at")
	private Instant licenseFilesPurgeStartedAt;

	@Column(name = "identity_purged_at")
	private Instant identityPurgedAt;

	protected DoctorVerification() {
	}

	/** A new {@code PENDING} request with its consent snapshot (BR-31). */
	public DoctorVerification(UUID accountId, VerificationType type, String licenseNumber, String specialty,
			String professionalTitle, String workplace, short practiceStartYear, Instant consentedAt,
			String consentVersion) {
		this.accountId = Objects.requireNonNull(accountId, "accountId");
		this.type = Objects.requireNonNull(type, "type");
		this.licenseNumber = Objects.requireNonNull(licenseNumber, "licenseNumber");
		this.specialty = Objects.requireNonNull(specialty, "specialty");
		this.professionalTitle = Objects.requireNonNull(professionalTitle, "professionalTitle");
		this.workplace = Objects.requireNonNull(workplace, "workplace");
		this.practiceStartYear = practiceStartYear;
		this.consentedAt = Objects.requireNonNull(consentedAt, "consentedAt");
		this.consentVersion = Objects.requireNonNull(consentVersion, "consentVersion");
	}

	public void approve(Instant now) {
		this.status = VerificationStatus.APPROVED;
		this.decidedAt = now;
	}

	public void reject(String reason, Instant now) {
		this.status = VerificationStatus.REJECTED;
		this.rejectionReason = Objects.requireNonNull(reason, "reason");
		this.decidedAt = now;
	}

	public void revoke(String reason, Instant now) {
		this.status = VerificationStatus.REVOKED;
		this.revocationReason = Objects.requireNonNull(reason, "reason");
		this.decidedAt = now;
	}

	/** A pending request dropped by the system when its owner is revoked. */
	public void cancel() {
		this.status = VerificationStatus.CANCELLED;
	}

	/** REJECTED back to PENDING; the earlier rejection stays in the history. */
	public void reopen() {
		this.status = VerificationStatus.PENDING;
		this.rejectionReason = null;
		this.decidedAt = null;
		this.licenseFilesPurgeAt = null;
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public VerificationType getType() {
		return type;
	}

	public VerificationStatus getStatus() {
		return status;
	}

	public String getLicenseNumber() {
		return licenseNumber;
	}

	public String getSpecialty() {
		return specialty;
	}

	public String getProfessionalTitle() {
		return professionalTitle;
	}

	public String getWorkplace() {
		return workplace;
	}

	public Short getPracticeStartYear() {
		return practiceStartYear;
	}

	public Instant getConsentedAt() {
		return consentedAt;
	}

	public String getConsentVersion() {
		return consentVersion;
	}

	public String getRejectionReason() {
		return rejectionReason;
	}

	public String getRevocationReason() {
		return revocationReason;
	}

	public Instant getSubmittedAt() {
		return submittedAt;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

	public Instant getLicenseFilesPurgeAt() {
		return licenseFilesPurgeAt;
	}

	public Instant getLicenseFilesPurgeStartedAt() {
		return licenseFilesPurgeStartedAt;
	}

	public Instant getIdentityPurgedAt() {
		return identityPurgedAt;
	}

}
