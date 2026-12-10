package com.mediq.social.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mediq.common.api.AppException;
import com.mediq.common.api.FieldErrorCode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.UniqueElements;
import tools.jackson.databind.annotation.JsonDeserialize;

/** The body for replies and edits, with the fields common to all comment writes. */
public class CommentContentRequest {

	@JsonProperty
	@NotBlank
	@Size(max = 2000)
	private String content;

	@JsonProperty
	@JsonDeserialize(contentUsing = CanonicalUuidDeserializer.class)
	@NotNull
	@Size(max = 3)
	@UniqueElements
	private List<@NotNull(message = "INVALID_IMAGE_ID") UUID> imageIds = List.of();

	private String unknownField;

	@JsonAnySetter
	void captureUnknownField(String name, Object value) {
		if (unknownField == null) {
			unknownField = name;
		}
	}

	public void validateAllowedFields() {
		if (unknownField != null) {
			throw AppException.validation(unknownField, FieldErrorCode.INVALID_FORMAT);
		}
	}

	public String content() {
		return content;
	}

	public List<UUID> imageIds() {
		return imageIds;
	}

}
