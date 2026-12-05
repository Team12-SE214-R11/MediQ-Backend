package com.mediq.user.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.LinkedHashSet;
import java.util.Set;
import com.mediq.common.api.ValidDisplayName;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code PATCH /api/v1/users/me} (API-USR-02). A class rather than a record because {@code bio} has three
 * states that a record cannot tell apart: absent (keep), empty string (clear) and an explicit null (rejected). The
 * setter runs only when the property is present in the JSON, which is how {@link #isBioProvided()} is known.
 *
 * <p>Unknown properties are collected and rejected by the controller ({@code additionalProperties: false}): email,
 * username, role and avatar cannot be changed here. {@code @JsonIgnoreProperties(ignoreUnknown = false)} cannot do
 * this, because {@code false} is the annotation default and leaves the mapper-wide setting in charge.
 */
public final class UpdateProfileRequest {

	@NotBlank
	@Size(min = 3, max = 100)
	@ValidDisplayName
	private String displayName;

	@Size(max = 500)
	private String bio;

	private boolean bioProvided;

	private final Set<String> unknownFields = new LinkedHashSet<>();

	public String getDisplayName() {
		return displayName;
	}

	@JsonProperty("displayName")
	public void setDisplayName(String displayName) {
		this.displayName = displayName;
	}

	public String getBio() {
		return bio;
	}

	@JsonProperty("bio")
	public void setBio(String bio) {
		this.bio = bio;
		this.bioProvided = true;
	}

	/** True when the JSON contained {@code bio}, even as null. */
	@JsonIgnore
	public boolean isBioProvided() {
		return bioProvided;
	}

	/** True when the JSON contained {@code "bio": null}, which the contract rejects. */
	@JsonIgnore
	public boolean isBioExplicitNull() {
		return bioProvided && bio == null;
	}

	/** Called by Jackson for every JSON property that matches no field above. */
	@JsonAnySetter
	public void captureUnknownField(String name, Object value) {
		unknownFields.add(name);
	}

	/** Names of the properties the client sent that this endpoint does not accept, in request order. */
	public Set<String> unknownFieldNames() {
		return unknownFields;
	}

}
