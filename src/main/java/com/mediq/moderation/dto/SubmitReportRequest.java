package com.mediq.moderation.dto;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mediq.moderation.entity.Report;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/reports} (API-ADM-01, UC-ADM-001).
 * Rejects unrecognised properties to enforce {@code additionalProperties: false}.
 */
public final class SubmitReportRequest {

	@NotNull
	private Report.TargetType targetType;

	@NotNull
	private UUID targetId;

	@NotBlank
	@Size(max = 1000)
	private String reason;

	private final Set<String> unknownFields = new LinkedHashSet<>();

	public Report.TargetType getTargetType() {
		return targetType;
	}

	@JsonProperty("targetType")
	public void setTargetType(Report.TargetType targetType) {
		this.targetType = targetType;
	}

	public UUID getTargetId() {
		return targetId;
	}

	@JsonProperty("targetId")
	public void setTargetId(UUID targetId) {
		this.targetId = targetId;
	}

	public String getReason() {
		return reason;
	}

	@JsonProperty("reason")
	public void setReason(String reason) {
		this.reason = reason;
	}

	/** Captures unrecognised JSON keys for {@code additionalProperties: false} validation. */
	@JsonAnySetter
	public void captureUnknown(String name, Object value) {
		unknownFields.add(name);
	}

	/** Returns unrecognised JSON property names in arrival order. */
	@JsonIgnore
	public Set<String> unknownFieldNames() {
		return Collections.unmodifiableSet(unknownFields);
	}

}
