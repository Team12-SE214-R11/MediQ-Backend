package com.mediq.social.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mediq.content.ContentRootService.RootType;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.annotation.JsonDeserialize;

/** API-SOC-20 rejects properties outside the three fields below. */
public final class BookmarkRequest {

	@NotNull
	private final RootType targetType;

	@NotNull
	@JsonDeserialize(using = CanonicalUuidDeserializer.class)
	private final UUID targetId;

	@NotNull
	private final Boolean bookmarked;

	private String unknownField;

	@JsonCreator
	public BookmarkRequest(@JsonProperty("targetType") RootType targetType, @JsonProperty("targetId") UUID targetId,
			@JsonProperty("bookmarked") Boolean bookmarked) {
		this.targetType = targetType;
		this.targetId = targetId;
		this.bookmarked = bookmarked;
	}

	public RootType targetType() {
		return targetType;
	}

	public UUID targetId() {
		return targetId;
	}

	public Boolean bookmarked() {
		return bookmarked;
	}

	@JsonAnySetter
	public void captureUnknownField(String name, Object value) {
		if (unknownField == null) {
			unknownField = name;
		}
	}

	public String unknownField() {
		return unknownField;
	}

}
