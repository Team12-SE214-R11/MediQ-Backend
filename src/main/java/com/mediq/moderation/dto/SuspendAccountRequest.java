package com.mediq.moderation.dto;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/admin/accounts/{userId}/suspend} (API-ADM-12, UC-ADM-010).
 * A class rather than a record so missing {@code days} (422 {@code REQUIRED}) can be distinguished from explicit
 * {@code "days": null} (indefinite suspension), and unknown fields can be rejected ({@code additionalProperties: false}).
 */
public final class SuspendAccountRequest {

	@Min(1)
	@Max(365)
	private Integer days;

	@Size(max = 1000)
	private String reason;

	private boolean daysProvided;

	private final Set<String> unknownFields = new LinkedHashSet<>();

	/** Number of suspension days (1..365), or {@code null} for indefinite suspension. */
	public Integer getDays() {
		return days;
	}

	/** Records {@code days} and marks the property as explicitly present in JSON. */
	@JsonProperty("days")
	public void setDays(Integer days) {
		this.days = days;
		this.daysProvided = true;
	}

	/** Optional suspension reason (up to 1,000 characters). */
	public String getReason() {
		return reason;
	}

	/** Sets the optional suspension reason. */
	@JsonProperty("reason")
	public void setReason(String reason) {
		this.reason = reason;
	}

	/** True when JSON explicitly contained the {@code days} key (including {@code "days": null}). */
	@JsonIgnore
	public boolean isDaysProvided() {
		return daysProvided;
	}

	/** Captures any unrecognised JSON property so {@code additionalProperties: false} can be enforced. */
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
