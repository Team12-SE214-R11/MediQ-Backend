package com.mediq.social.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mediq.social.entity.Vote.State;
import jakarta.validation.constraints.NotNull;

public final class VoteRequest {

	@JsonProperty("state")
	@NotNull
	private State state;

	private String unknownField;

	public State state() {
		return state;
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
