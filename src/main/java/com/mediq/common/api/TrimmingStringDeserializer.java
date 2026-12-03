package com.mediq.common.api;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.StringDeserializer;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.type.LogicalType;

/**
 * Strips surrounding whitespace from every JSON string (SRS 3.1.3.1). Passwords are trimmed like any other field,
 * on every endpoint including login, so a password is always compared in the same form it was stored.
 */
final class TrimmingStringDeserializer extends StdScalarDeserializer<String> {

	TrimmingStringDeserializer() {
		super(String.class);
	}

	@Override
	public String deserialize(JsonParser parser, DeserializationContext context) {
		// A number or boolean is not text; reject it instead of converting it.
		JsonToken token = parser.currentToken();
		if (token != JsonToken.VALUE_STRING && token.isScalarValue()) {
			return (String) context.handleUnexpectedToken(String.class, parser);
		}
		String value = StringDeserializer.instance.deserialize(parser, context);
		return value == null ? null : value.strip();
	}

	@Override
	public LogicalType logicalType() {
		return LogicalType.Textual;
	}

	@Override
	public Object getEmptyValue(DeserializationContext context) {
		return "";
	}

}
