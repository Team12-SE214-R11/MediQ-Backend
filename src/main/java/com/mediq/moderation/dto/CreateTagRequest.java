package com.mediq.moderation.dto;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/admin/tags} (API-ADM-14, UC-ADM-012).
 * Rejects unrecognised properties to enforce {@code additionalProperties: false}.
 */
public final class CreateTagRequest {

	@NotBlank
	@Size(max = 100)
	private String name;

	private final Set<String> unknownFields = new LinkedHashSet<>();

	/** Trimmed, non-blank tag name (1..100 characters). */
	public String getName() {
		return name;
	}

	/** Sets the tag name. */
	@JsonProperty("name")
	public void setName(String name) {
		this.name = name;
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
