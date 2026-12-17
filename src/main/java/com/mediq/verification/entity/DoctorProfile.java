package com.mediq.verification.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * Public professional profile of a doctor ({@code doctor_profiles}, one row per account). Approving a request
 * creates or refreshes it (NFR-06.9, Admin workflow); the doctor can only switch {@code hidden} (BR-32).
 */
@Entity
@Table(name = "doctor_profiles")
public class DoctorProfile {

	@Id
	@Generated
	@ColumnDefault("gen_random_uuid()")
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "account_id", nullable = false, updatable = false)
	private UUID accountId;

	@Column(name = "license_number", nullable = false, length = 50)
	private String licenseNumber;

	@Column(name = "specialty", nullable = false, length = 100)
	private String specialty;

	@Column(name = "professional_title", nullable = false, length = 100)
	private String professionalTitle;

	@Column(name = "workplace", nullable = false, length = 200)
	private String workplace;

	@Column(name = "practice_start_year", nullable = false)
	private short practiceStartYear;

	@Column(name = "hidden", nullable = false)
	private boolean hidden;

	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	/** Stamped by the {@code updated_at} trigger; Hibernate reads it back after every insert and update. */
	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	protected DoctorProfile() {
	}

	public DoctorProfile(UUID accountId, String licenseNumber, String specialty, String professionalTitle,
			String workplace, short practiceStartYear) {
		this.accountId = Objects.requireNonNull(accountId, "accountId");
		this.licenseNumber = Objects.requireNonNull(licenseNumber, "licenseNumber");
		this.specialty = Objects.requireNonNull(specialty, "specialty");
		this.professionalTitle = Objects.requireNonNull(professionalTitle, "professionalTitle");
		this.workplace = Objects.requireNonNull(workplace, "workplace");
		this.practiceStartYear = practiceStartYear;
	}

	/** Copies the newly approved professional fields; the owner's {@code hidden} choice is kept. */
	public void refresh(String licenseNumber, String specialty, String professionalTitle, String workplace,
			short practiceStartYear) {
		this.licenseNumber = Objects.requireNonNull(licenseNumber, "licenseNumber");
		this.specialty = Objects.requireNonNull(specialty, "specialty");
		this.professionalTitle = Objects.requireNonNull(professionalTitle, "professionalTitle");
		this.workplace = Objects.requireNonNull(workplace, "workplace");
		this.practiceStartYear = practiceStartYear;
	}

	public UUID getId() {
		return id;
	}

	public UUID getAccountId() {
		return accountId;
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

	public short getPracticeStartYear() {
		return practiceStartYear;
	}

	public boolean isHidden() {
		return hidden;
	}

	public void setHidden(boolean hidden) {
		this.hidden = hidden;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

}
