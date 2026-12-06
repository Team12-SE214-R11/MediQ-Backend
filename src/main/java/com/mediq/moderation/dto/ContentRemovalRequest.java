package com.mediq.moderation.dto;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mediq.moderation.ContentType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/admin/content-removals} (API-ADM-09, UC-ADM-008).
 * Rejects unrecognised properties to enforce {@code additionalProperties: false}.
 */
public final class ContentRemovalRequest {

	@NotNull
	private ContentType contentType;

	@NotNull
	private UUID contentId;

	@Size(max = 1000)
	private String reason;

	private final Set<String> unknownFields = new LinkedHashSet<>();

	public ContentType getContentType() {
		return contentType;
	}

	@JsonProperty("contentType")
	public void setContentType(ContentType contentType) {
		this.contentType = contentType;
	}

	public UUID getContentId() {
		return contentId;
	}

	@JsonProperty("contentId")
	public void setContentId(UUID contentId) {
		this.contentId = contentId;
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
