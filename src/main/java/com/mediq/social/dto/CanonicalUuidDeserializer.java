package com.mediq.social.dto;

import java.util.UUID;
import java.util.regex.Pattern;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;

/** Social request identifiers use OpenAPI UUID strings. */
final class CanonicalUuidDeserializer extends StdScalarDeserializer<UUID> {

	private static final Pattern UUID_FORMAT = Pattern.compile("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}");

	CanonicalUuidDeserializer() {
		super(UUID.class);
	}

	@Override
	public UUID deserialize(JsonParser parser, DeserializationContext context) {
		if (!parser.hasToken(JsonToken.VALUE_STRING)) {
			return (UUID) context.handleUnexpectedToken(UUID.class, parser);
		}
		String value = parser.getString().strip();
		if (!UUID_FORMAT.matcher(value).matches()) {
			return (UUID) context.handleWeirdStringValue(UUID.class, value, "Expected a UUID string");
		}
		return UUID.fromString(value);
	}

}
