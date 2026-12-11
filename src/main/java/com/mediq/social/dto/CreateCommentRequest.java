package com.mediq.social.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mediq.content.ContentRootService.RootType;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.annotation.JsonDeserialize;

/** The POST /comments body locates the root. Replies inherit their root instead. */
public final class CreateCommentRequest extends CommentContentRequest {

	@JsonProperty
	@NotNull
	private RootType rootType;

	@JsonProperty
	@JsonDeserialize(using = CanonicalUuidDeserializer.class)
	@NotNull
	private UUID rootId;

	public RootType rootType() {
		return rootType;
	}

	public UUID rootId() {
		return rootId;
	}

}
