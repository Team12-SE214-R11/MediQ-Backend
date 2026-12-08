package com.mediq.verification.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Doctor verification submission mapped to {@code doctor_verifications} (CLASS-02, STD-03, BR-04/28/31/33).
 */
@Entity
@Table(name = "doctor_verifications")
public class DoctorVerification {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "account_id", nullable = false, updatable = false)
	private UUID accountId;

	@Enumerated(EnumType.STRING)
	@Column(name = "type", nullable = false, length = 20)
	private Type type;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private Status status = Status.PENDING;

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

	@Column(name = "consented_at", nullable = false)
	private Instant consentedAt;

	@Column(name = "consent_version", nullable = false, length = 20)
	private String consentVersion;

	@Column(name = "rejection_reason", length = 1000)
	private String rejectionReason;

	@Column(name = "revocation_reason", length = 1000)
	private String revocationReason;

	@Column(name = "submitted_at", nullable = false, updatable = false)
	private Instant submittedAt;

	@Column(name = "decided_at")
	private Instant decidedAt;

	@Column(name = "license_files_purge_at", insertable = false, updatable = false)
	private Instant licenseFilesPurgeAt;

	@Column(name = "license_files_purge_started_at")
	private Instant licenseFilesPurgeStartedAt;

	@Column(name = "identity_purged_at")
	private Instant identityPurgedAt;

	protected DoctorVerification() {
	}

	/** Creates a {@code PENDING} doctor verification submission. */
	public DoctorVerification(UUID accountId, Type type, String licenseNumber, String specialty,
			String professionalTitle, String workplace, short practiceStartYear, Instant consentedAt,
			String consentVersion, Instant submittedAt) {
		this.accountId = Objects.requireNonNull(accountId, "accountId");
		this.type = Objects.requireNonNull(type, "type");
		this.licenseNumber = Objects.requireNonNull(licenseNumber, "licenseNumber");
		this.specialty = Objects.requireNonNull(specialty, "specialty");
		this.professionalTitle = Objects.requireNonNull(professionalTitle, "professionalTitle");
		this.workplace = Objects.requireNonNull(workplace, "workplace");
		this.practiceStartYear = practiceStartYear;
		this.consentedAt = Objects.requireNonNull(consentedAt, "consentedAt");
		this.consentVersion = Objects.requireNonNull(consentVersion, "consentVersion");
		this.submittedAt = Objects.requireNonNull(submittedAt, "submittedAt");
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public Type getType() {
		return type;
	}

	public Status getStatus() {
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

	/** Submission origin matching {@code chk_doctor_verifications_type}. */
	public enum Type {
		NEW, RESUBMISSION, UPDATE
	}

	/** Review lifecycle status matching {@code chk_doctor_verifications_status}. */
	public enum Status {
		PENDING, APPROVED, REJECTED, REVOKED, CANCELLED
	}

}
