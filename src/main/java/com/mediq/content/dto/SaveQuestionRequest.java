package com.mediq.content.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /questions} and {@code PUT /questions/{id}} (API-SOC-01, API-SOC-02). Limits: NFR-06.13. */
public record SaveQuestionRequest(
		@NotBlank @Size(max = 300) String title,
		@NotBlank @Size(max = 10000) String body,
		@NotNull @Size(min = 1, max = 5) List<@NotNull UUID> tagIds,
		@Size(max = 5) List<@NotNull UUID> imageIds) {

	/** The image list, empty when the client sent none. */
	public List<UUID> imageIdsOrEmpty() {
		return imageIds == null ? List.of() : imageIds;
	}

}
