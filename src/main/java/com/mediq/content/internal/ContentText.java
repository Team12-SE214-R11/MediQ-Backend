package com.mediq.content.internal;

import java.util.regex.Pattern;

/** Text helpers for list excerpts and search input. */
final class ContentText {

	static final int EXCERPT_LENGTH = 200;

	private static final Pattern CODE_FENCE = Pattern.compile("```[\\s\\S]*?```");
	private static final Pattern IMAGE_OR_LINK = Pattern.compile("!?\\[([^\\]]*)\\]\\([^)]*\\)");
	private static final Pattern MARKDOWN_MARKS = Pattern.compile("[#>*_`~|]+");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private ContentText() {
	}

	/** Plain-text start of a Markdown body for feeds and search results, without formatting marks. */
	static String excerpt(String markdown) {
		String text = CODE_FENCE.matcher(markdown).replaceAll(" ");
		text = IMAGE_OR_LINK.matcher(text).replaceAll("$1");
		text = MARKDOWN_MARKS.matcher(text).replaceAll(" ");
		text = WHITESPACE.matcher(text).replaceAll(" ").strip();
		if (text.codePointCount(0, text.length()) <= EXCERPT_LENGTH) {
			return text;
		}
		int end = text.offsetByCodePoints(0, EXCERPT_LENGTH);
		return text.substring(0, end).stripTrailing() + "…";
	}

	/** Escapes LIKE wildcards with {@code !}, matching {@code escape '!'} in the repository queries. */
	static String escapeLike(String value) {
		return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
	}

}
